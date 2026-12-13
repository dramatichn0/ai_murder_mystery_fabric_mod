"""Проводной протокол и валидация loopback-сайдкара детектива."""
from __future__ import annotations
import base64, binascii, re
from typing import Any

MAX_BODY_BYTES = 6 * 1024 * 1024
MAX_TEXT_CHARS = 4000
MAX_HISTORY = 8
MAX_FACTS = 64
MAX_AUDIO_SECONDS = 45
MAX_TTS_CHARS = 600
MAX_TTS_BATCH = 3
EMOTIONS = ("neutral", "happy", "sad", "angry", "fearful", "surprised", "disgusted", "suspicious", "confident")
SPEAKERS = ("aiden", "dylan", "eric", "ono_anna", "ryan", "serena", "sohee", "uncle_fu", "vivian")
ROLES = ("user", "assistant")

class RequestError(ValueError):
    def __init__(self, code: str, message: str, status: int = 400):
        super().__init__(message); self.code, self.message, self.status = code, message, status

def _str(obj: Any, name: str, max_chars: int, required=True) -> str:
    if obj is None and not required: return ""
    if not isinstance(obj, str) or not obj.strip():
        raise RequestError("invalid_field", f"{name} должен быть непустой строкой")
    if len(obj) > max_chars: raise RequestError("input_too_large", f"{name} превышает {max_chars} символов", 413)
    return obj.strip()

def _obj(body: Any) -> dict:
    if not isinstance(body, dict): raise RequestError("invalid_json", "запрос должен быть JSON-объектом")
    return body

def decode_audio(body: dict) -> bytes:
    raw = body.get("audio_base64")
    if not isinstance(raw, str): raise RequestError("invalid_field", "audio_base64 обязателен")
    if len(raw) > MAX_BODY_BYTES * 2: raise RequestError("input_too_large", "аудио слишком большое", 413)
    try: data = base64.b64decode(raw, validate=True)
    except (ValueError, binascii.Error): raise RequestError("invalid_audio", "audio_base64 — некорректный base64")
    if len(data) > MAX_BODY_BYTES: raise RequestError("input_too_large", "аудио слишком большое", 413)
    return data

def validate_stt(body: Any) -> tuple[dict, bytes]:
    b = _obj(body); return b, decode_audio(b)

def _whitelisted(value: Any, name: str, allowed: tuple[str, ...], error: str) -> str:
    v = str(value or "").lower()
    if v not in allowed: raise RequestError("invalid_field", error)
    return v

def validate_tts(body: Any) -> dict:
    b = _obj(body); b["voice_instruct"] = b.get("voice_instruct", "")
    if not isinstance(b["voice_instruct"], str) or len(b["voice_instruct"]) > 400: raise RequestError("input_too_large", "voice_instruct превышает 400 символов", 413)
    if "texts" in b:
        texts = b.get("texts")
        if not isinstance(texts, list) or not 1 <= len(texts) <= MAX_TTS_BATCH: raise RequestError("invalid_field", f"texts должен быть массивом из 1..{MAX_TTS_BATCH} строк")
        b["texts"] = [_str(t, "texts[i]", MAX_TTS_CHARS) for t in texts]
        count = len(b["texts"])
        def listed(key: str) -> list[Any]:
            raw = b.get(key, [])
            if not isinstance(raw, list): return [raw]
            return raw
        speakers = listed("speakers") or ["serena"] * count
        if len(speakers) == 1 and count > 1: speakers = speakers * count
        if not 1 <= len(speakers) <= count: raise RequestError("invalid_speaker", "speakers должен соответствовать texts")
        b["speakers"] = [_whitelisted(s, "speaker", SPEAKERS, "speaker должен быть одним из точных CustomVoice-спикеров") for s in speakers]
        emotions = listed("emotions") or ["neutral"] * count
        if len(emotions) == 1 and count > 1: emotions = emotions * count
        if len(emotions) != count: raise RequestError("invalid_emotion", "emotions должен соответствовать texts")
        b["emotions"] = [_whitelisted(e, "emotion", EMOTIONS, "emotion вне строгого белого списка") for e in emotions]
        return b
    b["text"] = _str(b.get("text"), "text", MAX_TTS_CHARS)
    b["speaker"] = _whitelisted(b.get("speaker"), "speaker", SPEAKERS, "speaker должен быть одним из точных CustomVoice-спикеров")
    b["emotion"] = _whitelisted(b.get("emotion", "neutral"), "emotion", EMOTIONS, "emotion вне строгого белого списка")
    return b

def validate_dialogue(body: Any) -> dict:
    b = _obj(body); b["text"] = _str(b.get("text"), "text", MAX_TEXT_CHARS)
    b["npc_name"] = _str(b.get("npc_name", "NPC"), "npc_name", 120)
    facts = b.get("allowed_facts", [])
    if not isinstance(facts, list): raise RequestError("invalid_field", "allowed_facts должен быть массивом")
    if len(facts) > MAX_FACTS: raise RequestError("input_too_large", "слишком много фактов", 413)
    clean = []
    for f in facts:
        if not isinstance(f, dict): raise RequestError("invalid_field", "факт должен быть объектом")
        clean.append({"id": _str(f.get("id"), "fact.id", 120), "text": _str(f.get("text"), "fact.text", 600)})
    b["allowed_facts"] = clean
    hist = b.get("history", [])
    if not isinstance(hist, list) or len(hist) > MAX_HISTORY: raise RequestError("invalid_field", "история слишком большая")
    for x in hist:
        if not isinstance(x, dict) or x.get("role") not in ROLES: raise RequestError("invalid_field", "некорректная запись истории")
    b["history"] = [{"role": x["role"], "text": _str(x.get("text"), "history.text", 1000)} for x in hist]
    persona = b.get("persona", "")
    if not isinstance(persona, str) or len(persona) > 400: raise RequestError("invalid_field", "persona должна быть не длиннее 400 символов")
    b["persona"] = persona
    if len({x["id"] for x in clean}) != len(clean): raise RequestError("invalid_field", "дубликаты ID фактов")
    if sum(len(x["id"]) + len(x["text"]) for x in clean) + sum(len(x["text"]) for x in b["history"]) + len(b["text"]) + len(persona) + len(b["npc_name"]) > 3500:
        raise RequestError("input_too_large", "суммарный контекст диалога превышает 3500 символов", 413)
    return b

def validate_ambient(body: Any) -> dict:
    """Короткий текстовый обмен об отношениях; полей TTS намеренно нет."""
    b = _obj(body)
    b["first_name"] = _str(b.get("first_name"), "first_name", 64)
    b["second_name"] = _str(b.get("second_name"), "second_name", 64)
    b["relationship"] = _str(b.get("relationship"), "relationship", 80)
    raw = b.get("fallback_lines")
    if not isinstance(raw, list) or len(raw) != 2:
        raise RequestError("invalid_field", "fallback_lines должен содержать ровно две реплики")
    b["fallback_lines"] = [_str(line, "fallback_lines[i]", 240) for line in raw]
    return b

def validate_request_id(body: dict) -> None:
    rid = body.get("request_id")
    if rid is not None and (not isinstance(rid, str) or len(rid) > 128 or not re.fullmatch(r"[A-Za-z0-9_.:-]+", rid)):
        raise RequestError("invalid_field", "request_id содержит недопустимые символы")

def audio_response(data: bytes, **extra: Any) -> dict:
    return {"audio_base64": base64.b64encode(data).decode("ascii"), **extra}

def audio_batch_response(clips: list[tuple[bytes, int]], **extra: Any) -> dict:
    return {"audios": [{"audio_base64": base64.b64encode(data).decode("ascii"), "duration_ms": duration} for data, duration in clips], **extra}
