"""Переносимая точка входа исполняемого файла; принимает только локальные пути, заданные оператором."""
from __future__ import annotations
import argparse, os, sys
from pathlib import Path

if __package__ in (None, ""):
    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from sidecar.config import Config
from sidecar.server import run

def _bootstrap_dll_paths():
    # Делает CUDA DLL torch (cudart/cublas/cudnn) доступными для CTranslate2 и порожденного llama-server. Никогда не фатально.
    try:
        import torch
        libdir=Path(torch.__file__).resolve().parent/"lib"
        if libdir.is_dir():
            os.add_dll_directory(str(libdir))
            entry=str(libdir); path=os.environ.get("PATH","")
            if entry.lower() not in path.lower(): os.environ["PATH"]=entry+os.pathsep+path
    except Exception: pass

def main(argv=None):
    _bootstrap_dll_paths()
    p=argparse.ArgumentParser(description="Локальный ML-сайдкар русской Minecraft-детективной игры")
    p.add_argument("--models-root", type=Path, required=True)
    p.add_argument("--llama-server", type=Path, required=False)
    p.add_argument("--parent-pid", type=int, default=0)
    p.add_argument("--port", type=int, default=0)
    p.add_argument("--profile", choices=("auto","cpu","6gb","8gb","12gb"), default="auto")
    p.add_argument("--threads", type=int, default=min(4,os.cpu_count() or 1))
    a=p.parse_args(argv)
    c=Config(models_root=a.models_root.resolve(),llama_server=a.llama_server.resolve() if a.llama_server else None,parent_pid=a.parent_pid,port=a.port,profile=a.profile,threads=a.threads)
    # Отсутствие моделей — честный деградировавший запуск, но никогда не тихая подмена модели.
    if c.llama_server and not c.llama_server.is_file(): print("warning: путь llama-server не является файлом",file=sys.stderr)
    run(c)

if __name__=="__main__": main()
