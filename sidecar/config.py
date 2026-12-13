"""Конфигурация, задаваемая доверенно при запуске. Ни один HTTP-эндпоинт не принимает пути файловой системы."""
from __future__ import annotations
from dataclasses import dataclass
from pathlib import Path
import os, shutil, subprocess

LLM_NAME = "QVikhr-3-4B-Instruction-Q4_K_M.gguf"
STT_NAME = "faster-whisper-large-v3-turbo"
TTS_NAME = "Qwen3-TTS-12Hz-0.6B-CustomVoice"

@dataclass(frozen=True)
class Profile:
    name: str
    llama_gpu_layers: int
    stt_device: str
    tts_device: str
    context_size: int = 4096
    # Намеренно оставляем VRAM для Minecraft. Это стартовые политики, а не бенчмарки.

def choose_profile(total_mb: int = 0, free_mb: int = 0, cuda: bool = False) -> Profile:
    if not cuda: raise RuntimeError("NVIDIA GPU недоступен; требуется режим полной выгрузки LLM на GPU")
    if total_mb < 5500 or free_mb < 3500: raise RuntimeError("Недостаточно видеопамяти для режима полной выгрузки LLM на GPU")
    if total_mb < 7500: return Profile("6gb-full-gpu", -1, "cuda", "cuda")
    if total_mb < 11500: return Profile("8gb-full-gpu", -1, "cuda", "cuda")
    return Profile("12gb-full-gpu", -1, "cuda", "cuda")

def nvidia_probe() -> dict:
    tool = shutil.which("nvidia-smi")
    if not tool: return {"available": False, "reason": "nvidia-smi не найден"}
    try:
        p = subprocess.run([tool, "--query-gpu=memory.total,memory.free,name", "--format=csv,noheader,nounits"], capture_output=True, text=True, timeout=5, check=True)
        first = p.stdout.splitlines()[0].split(",", 2)
        return {"available": True, "total_mb": int(first[0]), "free_mb": int(first[1]), "name": first[2].strip()}
    except (OSError, subprocess.SubprocessError, ValueError, IndexError):
        return {"available": False, "reason": "не удалось опросить NVIDIA"}

@dataclass(frozen=True)
class Config:
    models_root: Path
    llama_server: Path | None = None
    parent_pid: int = 0
    watchdog_seconds: int = 120
    port: int = 0
    threads: int = 4
    profile: str = "auto"
    startup_timeout: int = 180
    request_timeout: int = 120

    def __post_init__(self):
        if not self.models_root.is_absolute(): raise ValueError("models_root должен быть абсолютным путем")
        if self.llama_server and not self.llama_server.is_absolute(): raise ValueError("llama_server должен быть абсолютным путем")
        if not 0 <= self.port <= 65535: raise ValueError("некорректный порт")
        if not 1 <= self.threads <= 16: raise ValueError("threads должно быть 1..16")
        if not 30 <= self.watchdog_seconds <= 3600: raise ValueError("watchdog_seconds должно быть 30..3600")
        if self.profile not in ("auto", "cpu", "6gb", "8gb", "12gb"): raise ValueError("некорректный профиль")
        if not 10 <= self.startup_timeout <= 900 or not 1 <= self.request_timeout <= 600: raise ValueError("некорректный таймаут")
        if self.parent_pid < 0: raise ValueError("некорректный PID родителя")

    def paths(self) -> dict[str, Path]:
        return {"llm": self.models_root / LLM_NAME, "stt": self.models_root / STT_NAME, "tts": self.models_root / TTS_NAME}

    def preflight(self) -> dict[str, list[str]]:
        p = self.paths()
        return {
            "llm": [str(x) for x in (p["llm"], self.llama_server) if x is None or not x.is_file()],
            "stt": [str(p["stt"] / x) for x in ("model.bin", "config.json", "tokenizer.json") if not (p["stt"] / x).is_file()],
            "tts": [str(p["tts"] / x) for x in ("model.safetensors", "config.json", "speech_tokenizer/model.safetensors") if not (p["tts"] / x).is_file()],
        }

def offline_environment() -> None:
    for name in ("HF_HUB_OFFLINE", "TRANSFORMERS_OFFLINE", "HF_DATASETS_OFFLINE"):
        os.environ[name] = "1"
    os.environ["TOKENIZERS_PARALLELISM"] = "false"
    os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"

def profile_for(config: Config, probe: dict, cuda: bool) -> Profile:
    if config.profile == "cpu": return choose_profile()
    total, free = probe.get("total_mb", 0), probe.get("free_mb", 0)
    caps = {"6gb": 6000, "8gb": 8000, "12gb": 12000}
    if config.profile in caps: total = min(total, caps[config.profile])
    return choose_profile(total, free, cuda)
