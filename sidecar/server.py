"""Loopback HTTP-процесс. Сервер на stdlib; ограниченные соединения и слоты вывода по моделям."""
from __future__ import annotations
import contextlib, ctypes, json, os, secrets, signal, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from .audio import read_pcm16, wav_pcm16
from .config import Config, offline_environment, nvidia_probe, profile_for
from .models import STT, TTS, LLM, ModelFailure
from .llama import LlamaProcess
from .protocol import (MAX_BODY_BYTES, RequestError, validate_request_id, validate_stt,
                       validate_tts, validate_dialogue, validate_ambient, audio_response,
                       audio_batch_response, SPEAKERS, EMOTIONS)

class State:
    def __init__(self, config: Config):
        self.config=config; self.started=time.monotonic(); self.phase="starting"
        self.llm=LLM(config); self.stt=None; self.tts=None; self.tts_warmed=False; self.child=None
        self.errors={}; self.warnings=[]; self.profile=None; self.probe=None
        # Независимые слоты по моделям: диалог (LLM) и озвучка (TTS) не блокируют
        # друг друга. Замеры на RTX 3060 показали, что忧愁 parallel LLM/TTS не
        # конфликтуют (prompt-eval ~0.1с даже при фоновом синтезе), поэтому общего
        # gpu_lock нет. STT имеет свой слот.
        self.locks={"stt":threading.BoundedSemaphore(1),"tts":threading.BoundedSemaphore(1),"llm":threading.BoundedSemaphore(1)}; self.metrics_lock=threading.Lock()
        self.stop=threading.Event(); self.last_heartbeat=time.monotonic()
        self.counts={"stt":0,"tts":0,"dialogue":0,"ambient":0,"errors":0,"fallback":0}; self.times={}
    def health(self):
        off={"offloaded":self.child.offloaded_layers,"total":self.child.total_layers,"warning":self.child.offload_warning,"cuda_probe":getattr(self.child,"gpu_probe_warning",None)} if self.child else None
        return {"protocol":1,"state":self.phase,"pid":os.getpid(),"uptime_s":round(time.monotonic()-self.started,1),
                "components":{"llm":{"ready":self.llm.ready,"error":self.errors.get("llm"),"gpu_offload":off},"stt":{"ready":bool(self.stt and self.stt.ready),"error":self.errors.get("stt")},"tts":{"ready":bool(self.tts and self.tts.ready and self.tts_warmed),"error":self.errors.get("tts"),"fast_engine":bool(getattr(self.tts,"fast_engine",False))}},
                "capabilities":{"instruct":False,"emotions_text_ui":True,"tts_pcm16_wav_48k":bool(self.tts and self.tts.ready and self.tts_warmed),"speakers":list(SPEAKERS),"emotions":list(EMOTIONS)},
                "profile":vars(self.profile) if self.profile else None,"nvidia":self.probe,"warnings":list(self.warnings)}
    def record(self, name, elapsed):
        with self.metrics_lock:
            self.counts[name]+=1
            v=self.times.setdefault(name,{"samples":0,"last":0,"total":0,"min":None,"max":0})
            v["samples"]+=1; v["last"]=elapsed; v["total"]+=elapsed; v["min"]=elapsed if v["min"] is None else min(v["min"],elapsed); v["max"]=max(v["max"],elapsed)
    def bench(self):
        with self.metrics_lock:
            return {"counts":dict(self.counts),"times_ms":{k:dict(v,mean=round(v["total"]/v["samples"],2)) for k,v in self.times.items()},"scope":"только фактические запросы этого процесса; включает повтор загрузки адаптера, если был; без заявлений о производительности железа"}

class Handler(BaseHTTPRequestHandler):
    server_version="DetectiveSidecar/1"; protocol_version="HTTP/1.0"
    def setup(self):
        super().setup(); self.connection.settimeout(15)
    def log_message(self, fmt,*args): return
    @property
    def state(self): return self.server.state
    def send(self, code, obj):
        raw=json.dumps(obj,ensure_ascii=False,separators=(",",":"),allow_nan=False).encode("utf-8")
        self.close_connection=True
        self.send_response(code); self.send_header("Content-Type","application/json; charset=utf-8"); self.send_header("Content-Length",str(len(raw))); self.send_header("Cache-Control","no-store"); self.send_header("Connection","close"); self.end_headers()
        try: self.wfile.write(raw)
        except (BrokenPipeError,ConnectionError,OSError): pass
    def authorized(self):
        # Нет cookies/CORS; запросы из браузера не принимаются даже с утечным токеном.
        got=self.headers.get("Authorization","")
        if self.headers.get("Origin") is not None or not secrets.compare_digest(got.encode("utf-8"), ("Bearer "+self.server.token).encode("utf-8")):
            self.send(401,{"error":{"code":"unauthorized","message":"неверный bearer-токен или источник запроса"}}); return False
        return True
    def do_GET(self):
        if not self.authorized(): return
        if self.path=="/health": self.send(200,self.state.health())
        elif self.path=="/v1/bench": self.send(200,self.state.bench())
        else: self.send(404,{"error":{"code":"not_found","message":"неизвестный эндпоинт"}})
    def do_POST(self):
        if not self.authorized(): return
        try:
            if self.path not in ("/v1/stt","/v1/tts","/v1/dialogue","/v1/ambient","/v1/heartbeat","/v1/shutdown"):
                raise RequestError("not_found","неизвестный эндпоинт",404)
            if self.headers.get("Transfer-Encoding") is not None: raise RequestError("invalid_body","chunked-запросы не поддерживаются")
            lengths=self.headers.get_all("Content-Length",[])
            try: length=int(lengths[0]) if len(lengths)==1 else -1
            except ValueError: raise RequestError("invalid_body","некорректный Content-Length")
            if length < 0: raise RequestError("invalid_body","требуется ровно один Content-Length")
            if length > MAX_BODY_BYTES: raise RequestError("input_too_large","тело запроса превышает 6 МиБ",413)
            if self.headers.get_content_type()!="application/json": raise RequestError("invalid_body","требуется application/json",415)
            raw=self.rfile.read(length)
            if len(raw)!=length: raise RequestError("invalid_body","запрос обрезан")
            try: body=json.loads(raw.decode("utf-8"),parse_constant=lambda _: (_ for _ in ()).throw(ValueError("non-finite JSON")))
            except (ValueError,UnicodeError,RecursionError): raise RequestError("invalid_json","поврежденный JSON")
            if not isinstance(body,dict): raise RequestError("invalid_json","запрос должен быть JSON-объектом")
            validate_request_id(body)
            if self.path=="/v1/shutdown":
                self.send(200,{"ok":True}); self.server.request_shutdown(); return
            if self.path=="/v1/heartbeat":
                self.state.last_heartbeat=time.monotonic(); self.send(200,{"ok":True,"pid":os.getpid()}); return
            if self.state.phase=="starting": raise RequestError("starting","модели прогреваются",503)
            self.dispatch(body)
        except RequestError as e:
            with self.state.metrics_lock: self.state.counts["errors"]+=1
            self.send(e.status,{"error":{"code":e.code,"message":e.message}})
        except ModelFailure as e:
            with self.state.metrics_lock: self.state.counts["errors"]+=1
            self.send(503,{"error":{"code":"model_unavailable","message":str(e)[:500]}})
        except (TimeoutError,ConnectionError,OSError):
            self.send(408,{"error":{"code":"timeout","message":"таймаут чтения запроса или разрыв соединения"}})
        except Exception:
            with self.state.metrics_lock: self.state.counts["errors"]+=1
            self.send(500,{"error":{"code":"internal","message":"внутренняя ошибка sidecar"}})
    def dispatch(self, body):
        name=self.path.rsplit("/",1)[1]
        # Диалог обслуживает LLM; STT и TTS имеют собственные независимые слоты.
        model="llm" if name in ("dialogue","ambient") else name
        lock=self.state.locks[model]
        # Короткое ожидание сглаживает естественную конкуренцию (диалог + TTS),
        # не превращая её в 429/fallback. При затяжном запросе всё равно отдаём busy,
        # чтобы клиент мог применить свою retry-политику.
        if not lock.acquire(blocking=True, timeout=2.0):
            raise RequestError("busy",f"модель {model} занята другим запросом вывода",429)
        try:
            start=time.monotonic()
            if name=="stt":
                b,a=validate_stt(body); read_pcm16(a)
                if not self.state.stt or not self.state.stt.ready: raise ModelFailure("STT недоступен")
                out=self.state.stt.transcribe(a)
            elif name=="tts":
                b=validate_tts(body)
                if not self.state.tts or not self.state.tts.ready or not self.state.tts_warmed: raise ModelFailure("TTS недоступен: используйте вывод субтитрами")
                if "texts" in b:
                    clips=self.state.tts.synthesize_batch(b["texts"],b["speakers"],b["voice_instruct"])
                    out=audio_batch_response(clips,speakers=b["speakers"],emotions=b["emotions"],voice_instruct=b["voice_instruct"],instruct_applied=False)
                else:
                    data,dur=self.state.tts.synthesize(b["text"],b["speaker"],b["voice_instruct"])
                    out=audio_response(data,sample_rate=48000,channels=1,duration_ms=dur,speaker=b["speaker"],emotion=b["emotion"],voice_instruct=b["voice_instruct"],instruct_applied=False)
            elif name=="ambient":
                b=validate_ambient(body)
                try: out=self.state.llm.ambient(b)
                except (ModelFailure,ValueError):
                    out={"lines":b["fallback_lines"],"fallback":True}
                    with self.state.metrics_lock: self.state.counts["fallback"]+=1
            else:
                b=validate_dialogue(body)
                try: out=self.state.llm.prompt(b)
                except (ModelFailure,ValueError):
                    # Фолбэк никогда не повторяет ввод пользователя и не раскрывает факты вне одобренных вызывающей стороной.
                    out={"sentences":[{"text":"Мне об этом ничего не известно.","emotion":"neutral","fact_ids":[]}],"fallback":True}
                    with self.state.metrics_lock: self.state.counts["fallback"]+=1
            out["elapsed_ms"]=round((time.monotonic()-start)*1000)
            if "request_id" in body: out["request_id"]=body["request_id"]
            self.state.record(name,out["elapsed_ms"]); self.send(200,out)
        finally: lock.release()

class Server(ThreadingHTTPServer):
    daemon_threads=True; block_on_close=False; request_queue_size=8
    def __init__(self, addr, token, state):
        if addr[0]!="127.0.0.1": raise ValueError("только loopback")
        self.token=token; self.state=state; self.connections=threading.BoundedSemaphore(8)
        super().__init__(addr,Handler)
    def process_request(self,request,client_address):
        if not self.connections.acquire(blocking=False): self.shutdown_request(request); return
        try: super().process_request(request,client_address)
        except Exception: self.connections.release(); raise
    def process_request_thread(self,request,client_address):
        try: super().process_request_thread(request,client_address)
        finally: self.connections.release()
    def request_shutdown(self):
        self.state.stop.set()
        threading.Thread(target=self.shutdown,daemon=True).start()

def build_models(state: State):
    offline_environment(); missing=state.config.preflight()
    state.probe=nvidia_probe()
    # У llama-server свой CUDA-бэкенд; выгрузку LLM на GPU не привязываем к PyTorch.
    cuda=bool(state.probe.get("available"))
    if state.probe.get("available"):
        try:
            import torch
            torch_cuda=torch.cuda.is_available()
        except Exception: pass
        if not locals().get("torch_cuda", False): state.warnings.append("CUDA PyTorch недоступен; STT может работать на CPU; LLM остается на llama-server GPU")
    state.profile=profile_for(state.config,state.probe,cuda)
    if state.stop.is_set(): return
    for kind in ("llm","stt","tts"):
        if missing[kind]: state.errors[kind]="отсутствуют локальные файлы: "+", ".join(missing[kind])
    if not missing["llm"]:
        try:
            state.child=LlamaProcess(state.config,state.profile); state.child.start(state.stop)
            if state.stop.is_set(): state.child.close(); return
            state.llm.configure(state.child)
            # Реальная проверка выгрузки — в LlamaProcess.start (list-devices + лог запуска); ошибку поднимаем только по его отчету.
            if state.child.offload_error: raise RuntimeError(state.child.offload_error)
        except Exception as e:
            state.errors["llm"]=str(e)[:500]
            print("Не удалось запустить LLM: "+state.errors["llm"],file=sys.stderr,flush=True)
            if state.child: state.child.close()
    if not state.stop.is_set() and not missing["stt"]:
        state.stt=STT(state.config,state.profile)
        if not state.stt.ready and state.profile.stt_device=="cuda":
            state.errors["stt"]=state.stt.error or "не удалось загрузить STT на CUDA"
        if state.stt.ready:
            try:
                import array
                state.stt.transcribe(wav_pcm16(array.array("h",[0])*16000,16000))
            except Exception as e: state.stt.ready=False; state.errors["stt"]=f"ошибка прогрева: {type(e).__name__}"
        if not state.stt.ready: state.errors.setdefault("stt",state.stt.error)
    if not state.stop.is_set() and not missing["tts"]:
        state.tts=TTS(state.config,state.profile)
        if not state.tts.ready: state.errors["tts"]=state.tts.error
        # Статус быстрых путей и причины откатов попадают в warnings /health.
        state.warnings.extend(getattr(state.tts,"warnings",[]))
    if state.stop.is_set(): return
    state.last_heartbeat=time.monotonic()

def warmup(state: State):
    # Одноразовый фоновый прогрев: строит KV-кэш и CUDA-ядра; сервер никогда не помечается нездоровым.
    with contextlib.redirect_stdout(sys.stderr):
        if state.locks["llm"].acquire(blocking=False):
            try: state.llm.prompt({"npc_name":"Разогрев","persona":"","allowed_facts":[],"history":[],"text":"Привет"})
            except Exception as e: state.warnings.append(f"Ошибка прогрева LLM (не критично): {type(e).__name__}")
            finally: state.locks["llm"].release()
        if state.locks["tts"].acquire(blocking=False):
            try:
                if state.tts and state.tts.ready:
                    state.tts.synthesize("Привет.",SPEAKERS[0],"")
                    state.tts_warmed=True
            except Exception as e: state.warnings.append(f"Ошибка прогрева TTS (не критично): {type(e).__name__}")
            finally: state.locks["tts"].release()

def parent_alive(pid):
    if not pid: return True
    if os.name=="nt":
        k=ctypes.WinDLL("kernel32",use_last_error=True)
        k.OpenProcess.argtypes=[ctypes.c_uint32,ctypes.c_int,ctypes.c_uint32]; k.OpenProcess.restype=ctypes.c_void_p
        k.WaitForSingleObject.argtypes=[ctypes.c_void_p,ctypes.c_uint32]; k.WaitForSingleObject.restype=ctypes.c_uint32
        k.CloseHandle.argtypes=[ctypes.c_void_p]
        h=k.OpenProcess(0x100000,False,pid)
        if not h: return ctypes.get_last_error()==5  # отказ в доступе не доказывает смерть процесса.
        try: return k.WaitForSingleObject(h,0)==0x102
        finally: k.CloseHandle(h)
    try: os.kill(pid,0); return True
    except PermissionError: return True
    except ProcessLookupError: return False

def run(config: Config):
    token=os.environ.pop("DETECTIVE_SIDECAR_TOKEN","")
    if len(token)<32 or not token.isascii() or any(ord(x)<33 or ord(x)>126 for x in token): raise SystemExit("DETECTIVE_SIDECAR_TOKEN должен быть не короче 32 печатных ASCII-символов")
    state=State(config); srv=Server(("127.0.0.1",config.port),token,state)
    print(json.dumps({"event":"listening","protocol":1,"host":"127.0.0.1","port":srv.server_address[1],"pid":os.getpid()},separators=(",",":")),flush=True)
    def startup():
        # ML-библиотеки иногда печатают баннеры в stdout; единственная запись stdout — discovery.
        with contextlib.redirect_stdout(sys.stderr):
            try: build_models(state)
            except Exception as e: state.errors["startup"]=f"{type(e).__name__}: {e}"[:500]; state.phase="error"; print("Не удалось запустить sidecar: "+state.errors["startup"],file=sys.stderr,flush=True)
            else:
                warmup(state)
                core=state.llm.ready and bool(state.stt and state.stt.ready)
                state.phase="ready" if core and state.tts and state.tts.ready and state.tts_warmed else "degraded" if core else "error"
    threading.Thread(target=startup,daemon=True).start()
    def watch():
        while not state.stop.wait(1):
            if not parent_alive(config.parent_pid) or (state.phase!="starting" and time.monotonic()-state.last_heartbeat>config.watchdog_seconds):
                srv.request_shutdown(); return
            if state.child and state.llm.ready and state.child.process and state.child.process.poll() is not None:
                state.llm.ready=False; state.errors["llm"]="процесс llama-server завершился"; state.phase="error"
    threading.Thread(target=watch,daemon=True).start()
    for sig in (signal.SIGINT,signal.SIGTERM):
        signal.signal(sig,lambda *_:srv.request_shutdown())
    try: srv.serve_forever(poll_interval=.2)
    finally:
        state.stop.set(); srv.server_close()
        if state.child: state.child.close()
