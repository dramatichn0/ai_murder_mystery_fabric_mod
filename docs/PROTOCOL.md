# Протокол мод ↔ sidecar

## Транспорт

- **HTTP/1.0 по loopback** (`ThreadingHTTPServer`, connection close). Только `127.0.0.1`, максимум 8 соединений.
- Аутентификация: bearer-токен. Мод генерирует 48 случайных байт (`SecureRandom`) и передаёт их sidecar переменной окружения `DETECTIVE_SIDECAR_TOKEN`; каждый запрос несёт `Authorization: Bearer ...`. Сравнение — `secrets.compare_digest`.
- Запросы с заголовком `Origin` отклоняются (защита от браузера), кэш — `no-store`.
- Тело ≤6 МиБ, chunked не поддерживается. Путь к файлам через HTTP не передаётся никогда.
- `llama-server.exe` запускается sidecar с собственным токеном (`token_urlsafe(32)`).

## Обнаружение порта

Sidecar печатает в stdout **ровно одну строку** — JSON-объявление, по которому мод узнаёт адрес:

```json
{"event":"listening","protocol":1,"host":"127.0.0.1","port":54321}
```

Порт по умолчанию случайный (`--port 0`). Всё остальное общение — обычные HTTP-запросы.

## Эндпоинты

### GET /health
Готовность моделей. Мод опрашивает до 10 минут (`pollHealth()`), пока все три модели не загрузятся. В ответе также: `fast_engine` (CUDA-graph TTS), `gpu_offload`, `profile`, `nvidia`, `warnings`, `capabilities` (доступные speakers/emotions).

### GET /v1/bench
Метрики: counts и times_ms только фактически выполненных запросов. Доступна командой `/detective bench`.

### POST /v1/stt
Речь → текст. `audio_base64` — PCM16 mono 48 кГц, ≤45 секунд. Внутри: ресэмпл до 16 кГц, `faster-whisper large-v3-turbo`, `language="ru"`, `beam_size=1`, `vad_filter=True`.

### POST /v1/tts
Текст → WAV PCM16 48 кГц mono. Поля: `text` (≤600 символов), `speaker` (один из 9), `emotion` (одно из `neutral, happy, sad, angry, fearful, surprised, disgusted, suspicious, confident`). Batch: до 3 фраз (`speakBatch`). `voice_instruct` моделью не поддерживается — всегда пустая строка; эмоции передаются в субтитрах с цветовыми кодами на клиенте.

### POST /v1/dialogue
Реплика игрока → ответ NPC. Поля: `text`, `npc_name`, `persona`, `allowed_facts` (≤64 фактов — знания конкретного NPC без серверной истины), `history` (≤8 реплик, roles `user`/`assistant`), `request_id`. Исполнитель — `llama-server` (`QVikhr-3-4B-Instruction-Q4_K_M.gguf`).

### POST /v1/ambient
Фоновые реплики сценок отношений NPC (две реплики между двумя жильцами). Поддерживается sidecar'ом, но мод в текущей версии этот эндпоинт не вызывает — сценки отыгрываются локальными шаблонами и чатом.

### POST /v1/heartbeat
Пульс от мода каждые 5 секунд. 3 провала подряд → мод считает связь потерянной.

### POST /v1/shutdown
Управляемое завершение sidecar.

## Коды ошибок

| Код | HTTP | Смысл |
|---|---|---|
| `unauthorized` | 401 | Неверный/отсутствующий токен |
| `not_found` | 404 | Неизвестный путь |
| `invalid_body` | 400 | Некорректное тело |
| `input_too_large` | 413 | Тело/поле сверх лимита |
| `invalid_json` | 400 | Ошибка парсинга JSON |
| `invalid_field` | 400 | Нарушение валидации поля (`protocol.py`) |
| `busy` | 429 | Слот модели занят (в ответе — имя модели) |
| `starting` | 503 | Модели ещё грузятся |
| `model_unavailable` | 503 | Модель недоступна |
| `timeout` | 408 | Превышен таймаут обработки |
| `internal` | 500 | Внутренняя ошибка |

## Стратегия ретраев

- **Мод**: ретраит `busy` для TTS — окно 8 с с шагом 250 мс (`TtsPlaybackService`); **диалоги тоже ретраятся на 429** — до 45 с с шагом 1 с (`DialogueService.postDialogue`), после чего fallback-ответ «Мне об этом ничего не известно.».
- **Sidecar**: `llama.py` повторяет проверку CUDA один раз; иначе ошибки фатальны (тихий откат на CPU запрещён). CUDA-graph ускорение TTS отключается `DETECTIVE_TTS_EAGER=1`.
- **Fallback**: dialogue/ambient при недоступности LLM возвращают `fallback: true` с детерминированными шаблонными строками (без утечки фактов). Игра продолжается в деградировавшем режиме.

## Пер-модельные слоты

`server.py` держит semaphore на каждый слот: три независимых слота `stt`/`tts`/`llm` — диалог не блокирует TTS и STT, но два запроса одного слота одновременно невозможны (второй получает 429 после 2 с ожидания захвата). Поэтому в моде TTS обслуживается одним FIFO-воркером (`detective-tts-worker`).

## Состояние актуальности

Мод отмечает каждый async-запрос `epoch()` игры. Ответ применяется, только если: epoch не изменился, игрок и NPC живы, фаза соответствует (для диалогов — INVESTIGATION). Это отбрасывает «запаздевшие» ответы при смене раунда/фазы.
