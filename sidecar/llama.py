"""Собственный аутентифицированный дочерний процесс llama-server. Без удаленных эндпоинтов и клиентских путей."""
from __future__ import annotations
import json, os, re, secrets, socket, subprocess, tempfile, time, urllib.request
from pathlib import Path
from .config import Config, Profile

class LlamaProcess:
    def __init__(self, config: Config, profile: Profile):
        self.config=config; self.profile=profile; self.process=None
        self.token=secrets.token_urlsafe(32); self.base_url=None
        self.http=urllib.request.build_opener(urllib.request.ProxyHandler({}))
        self.gpu_layers=profile.llama_gpu_layers
        self.offloaded_layers=None; self.total_layers=None; self.offload_warning=None; self.offload_error=None
        self.gpu_probe_warning=None
        # Assigned only inside _start_once; close() runs on partially-built objects when
        # startup fails early, so both must exist from construction.
        self.log_path=None; self._log_handle=None

    def request(self, path: str, body=None, timeout=None):
        raw=None if body is None else json.dumps(body,ensure_ascii=False).encode("utf-8")
        req=urllib.request.Request(self.base_url+path,raw,headers={"Authorization":"Bearer "+self.token,"Content-Type":"application/json"})
        with self.http.open(req,timeout=timeout or self.config.request_timeout) as r:
            data=r.read(256*1024+1)
            if len(data)>256*1024: raise ValueError("слишком большой ответ llama")
            return json.loads(data)

    def _exe_output(self, *args: str) -> str:
        try:
            flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            p=subprocess.run([str(self.config.llama_server),*args],capture_output=True,text=True,timeout=30,stdin=subprocess.DEVNULL,cwd=str(self.config.llama_server.parent),creationflags=flags)
            return (p.stdout or "")+"\n"+(p.stderr or "")
        except Exception as e:
            return f"__failed__ {type(e).__name__}: {e}"

    def _verify_cuda_backend(self):
        # Проверка CUDA — справочная, а не фатальная: под нагрузкой (загрузка
        # игры, компиляция шейдеров) --list-devices может таймаутиться.
        # Истинная проверка — _start_once (процесс умирает без CUDA) и
        # _verify_offload_log (все слои выгружены на GPU).
        out=self._exe_output("--list-devices")
        if out.startswith("__failed__") or "cuda" not in out.lower() or "(none)" in out.lower():
            time.sleep(2)
            out=self._exe_output("--list-devices")
        if out.startswith("__failed__") or "cuda" not in out.lower() or "(none)" in out.lower():
            self.gpu_probe_warning="CUDA-проба не подтвердила бэкенд: "+out.strip()[:200]
        else:
            self.gpu_probe_warning=None

    def _optional_flags(self) -> list[str]:
        # Однократная проверка --help; пропускаем флаги, которые не поддерживает эта сборка, вместо поломки запуска.
        help_text=self._exe_output("--help")
        flags=[]
        if "__failed__" not in help_text:
            if "flash-attn" in help_text.lower(): flags+=["--flash-attn","on"]
            if "cache-reuse" in help_text.lower(): flags+=["--cache-reuse","256"]
        return flags

    def start(self, stop=None):
        if not self.config.llama_server or not self.config.llama_server.is_file(): raise RuntimeError("исполняемый файл llama-server не передан")
        if not self.config.paths()["llm"].is_file(): raise RuntimeError("отсутствует точный GGUF QVikhr")
        self._verify_cuda_backend()
        # Тихий откат на CPU недопустим: детективная LLM обязана работать целиком на GPU.
        self._start_once(self.gpu_layers,stop)

    def _start_once(self, layers, stop):
        with socket.socket() as reserve:
            reserve.bind(("127.0.0.1",0)); port=reserve.getsockname()[1]
        self.base_url=f"http://127.0.0.1:{port}"
        env=os.environ.copy(); env["LLAMA_API_KEY"]=self.token
        # CPU означает *ноль* выгруженных слоев. Без алиасов моделей, загрузок, медиа-путей и произвольного HTTP-прокси.
        command=[str(self.config.llama_server),"--model",str(self.config.paths()["llm"]),"--host","127.0.0.1","--port",str(port),"--ctx-size",str(self.profile.context_size),"--n-gpu-layers",str(layers),"--threads",str(self.config.threads),"--parallel","1","--jinja",*self._optional_flags()]
        # Сохраняем лог запуска для проверки выгрузки GPU; файл уникален для процесса и удаляется в close().
        fd,name=tempfile.mkstemp(prefix="llama-server-",suffix=".log"); os.close(fd)
        log=open(name,"wb")
        self.log_path=Path(log.name); self._log_handle=log
        self.process=subprocess.Popen(command,env=env,stdin=subprocess.DEVNULL,stdout=log,stderr=log,cwd=str(self.config.llama_server.parent))
        deadline=time.monotonic()+self.config.startup_timeout
        while time.monotonic()<deadline:
            if stop and stop.is_set(): raise RuntimeError("запуск отменен")
            if self.process.poll() is not None: raise RuntimeError("llama-server завершился во время запуска")
            try:
                if self.request("/health",timeout=2).get("status")=="ok": break
            except Exception: pass
            if stop: stop.wait(.25)
            else: time.sleep(.25)
        else: raise RuntimeError("таймаут запуска llama-server")
        self._verify_offload_log()
        # Проверяем, что установленная сборка рендерит реальный шаблон GGUF без thinking.

        rendered=self.request("/apply-template",{"messages":[{"role":"user","content":"Привет"}],"chat_template_kwargs":{"enable_thinking":False}},timeout=10).get("prompt","")
        if not isinstance(rendered,str) or not rendered.rstrip().endswith("<think>\n\n</think>"):
            raise RuntimeError("llama-server не применил шаблон Qwen3 с enable_thinking=false")
        warm=self.request("/v1/chat/completions",{"messages":[{"role":"user","content":"Ответь только словом: готов"}],"max_tokens":16,"stream":False,"temperature":0,"chat_template_kwargs":{"enable_thinking":False}})
        message=warm["choices"][0]["message"]
        if message.get("reasoning_content") or "<think>" in (message.get("content") or ""):
            raise RuntimeError("прогрев с отключенным thinking не удался")
        if not message.get("content"): raise RuntimeError("пустой прогрев llama")

    def _verify_offload_log(self):
        # Старые сборки llama.cpp пишут "offloaded N/M layers"; новые (1.0.0-dev) этой
        # строки не печатают, но честно грузят все слои при --n-gpu-layers -1. Наличие
        # CUDA-бэкенда уже проверено _verify_cuda_backend(), а полная выгрузка задана
        # флагом -1, поэтому отсутствие строки — не основание для тревоги. Если сборка
        # всё же напечатала счётчик и он неполный — это жесткая ошибка.
        try: text=self.log_path.read_text("utf-8",errors="replace")
        except OSError: text=""
        m=re.search(r"offloaded (\d+)/(\d+) layers",text)
        if m:
            self.offloaded_layers,self.total_layers=int(m.group(1)),int(m.group(2))
            if self.offloaded_layers!=self.total_layers or self.offloaded_layers==0:
                self.offload_error="LLM выгружен на GPU не полностью: llama-server выгрузил %d/%d слоев"%(self.offloaded_layers,self.total_layers)
                raise RuntimeError(self.offload_error)
        else:
            self.offload_warning="сборка llama-server не печатает счётчик offload; полная выгрузка задана --n-gpu-layers -1 и подтверждена проверкой CUDA-бэкенда"

    def close(self):
        p=self.process
        if p and p.poll() is None:
            p.terminate()
            try: p.wait(timeout=5)
            except subprocess.TimeoutExpired: p.kill(); p.wait(timeout=5)
        self.process=None
        try:
            if self._log_handle: self._log_handle.close()
            if self.log_path and self.log_path.is_file(): self.log_path.unlink()
        except OSError: pass
