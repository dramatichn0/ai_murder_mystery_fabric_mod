"""Ограниченный разбор PCM16 WAV. Тяжелые импорты ресемплера — только во время вывода."""
from __future__ import annotations
import array, io, math, sys, wave
from .protocol import MAX_AUDIO_SECONDS, RequestError

RATES = (8000, 12000, 16000, 22050, 24000, 32000, 44100, 48000)

def read_pcm16(data: bytes) -> tuple[array.array, int]:
    try:
        with wave.open(io.BytesIO(data), "rb") as f:
            rate, n = f.getframerate(), f.getnframes()
            if f.getnchannels() != 1 or f.getsampwidth() != 2 or f.getcomptype() != "NONE" or rate not in RATES:
                raise RequestError("invalid_audio", "ожидается PCM16 mono WAV с частотой из поддерживаемого диапазона 8..48 кГц")
            if not 0 < n <= rate * MAX_AUDIO_SECONDS: raise RequestError("input_too_large", "аудио должно быть 0..45 секунд", 413)
            frames = f.readframes(n)
            if len(frames) != n * 2: raise RequestError("invalid_audio", "WAV обрезан")
    except (wave.Error, EOFError, OSError, ValueError) as e:
        if isinstance(e, RequestError): raise
        raise RequestError("invalid_audio", "некорректный PCM WAV") from e
    pcm = array.array("h"); pcm.frombytes(frames)
    if sys.byteorder != "little": pcm.byteswap()
    return pcm, rate

def wav_pcm16(pcm: array.array, rate: int = 48000) -> bytes:
    copy = array.array("h", pcm)
    if sys.byteorder != "little": copy.byteswap()
    out = io.BytesIO()
    with wave.open(out, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate); w.writeframes(copy.tobytes())
    return out.getvalue()

def resample_float(samples, source: int, target: int):
    import numpy as np
    from scipy.signal import resample_poly
    a = np.asarray(samples, dtype=np.float32).reshape(-1)
    if not len(a) or len(a) > source * MAX_AUDIO_SECONDS: raise RequestError("invalid_audio", "сгенерированное аудио превышает лимит длительности")
    if not np.isfinite(a).all(): raise RequestError("invalid_audio", "аудио содержит нечисловые значения")
    if source != target:
        divisor = math.gcd(source, target)
        a = resample_poly(a, target // divisor, source // divisor).astype(np.float32)
    return a

def output_wav(samples, rate: int) -> tuple[bytes, int]:
    import numpy as np
    if rate not in RATES: raise RequestError("invalid_audio", "неподдерживаемая частота дискретизации модели")
    a = resample_float(samples, rate, 48000)
    pcm = array.array("h", np.rint(np.clip(a, -1, 1) * 32767).astype(np.int16).tolist())
    return wav_pcm16(pcm), round(len(pcm) / 48)
