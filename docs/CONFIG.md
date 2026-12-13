# Конфигурация

## game.json — `DetectiveConfig`

Файл `<gamedir>/detective/config/game.json`. Создаётся при первом запуске с дефолтами. Если файл содержит ошибки — мод сообщит об этом и **не перезапишет его**: исправьте вручную и выполните `/detective reload` (только в фазе LOBBY). Отсутствующие ключи автоматически дополняются дефолтами, поэтому старые конфиги продолжают работать.

| Поле | Дефолт | Описание |
|---|---|---|
| `investigationSeconds` | 60 | Длительность фазы расследования |
| `huntSeconds` | 60 | Длительность фазы охоты |
| `accusationTimeoutSeconds` | 40 | Таймаут обвинения |
| `punishmentSeconds` | 20 | Длительность фазы наказания невиновного |
| `mistakesAllowed` | 1 | Допустимое число ошибочных изгнаний |
| `huntBudget` | 1 | Сколько раз убийца может атаковать за охоту |
| `killerWinThreshold` | 3 | Порог победы убийцы |
| `npcCount` | 8 | Число NPC в раунде (см. npcs.json, 2–32) |
| `debug` | false | Включает `/detective skip\|phase\|debug ready` (готовность ML не подменяется) |
| `transcriptionActionbar` | true | Показывать транскрипт речи в actionbar |
| `ghostWhisperUses` | 1 | Число зарядов шёпота у погибшего следователя |

Валидация — `GameRules`: все четыре длительности фаз должны быть **положительными** (0 приравнивается к невалидному значению — фаза мгновенно завершится), бюджеты и пороги — неотрицательные; `npcCount ≥ 2`, `huntBudget ≤ npcCount + 1`.

> Радиус субтитров (24 блока), требования прямой видимости, громкость музыки и выбор GPU-профиля жёстко определены в коде и через game.json не настраиваются.

## npcs.json — `NpcProfiles`

Файл `<gamedir>/detective/config/npcs.json`. При отсутствии создаётся с 8 дефолтными жильцами (`Анна Миронова`, `Борис Лавров`, `Вера Соколова`, `Григорий Волков`, `Дарья Белова`, `Егор Климов`, `Жанна Орлова`, `Захар Мельник`).

Формат профиля (`NpcProfile`):

| Поле | Ограничение |
|---|---|
| `id` | `[a-z0-9_]{1,32}`, уникальный |
| `name` | ≤64 символов |
| `persona` | ≤400 символов; профессия извлекается из первой фразы (`role()`) |
| `speaker` | один из 9 голосов Qwen CustomVoice: `aiden, dylan, eric, ono_anna, ryan, serena, sohee, uncle_fu, vivian` |
| `relationships` | −100..100 к другим NPC |

Допустимо 1–32 профилей.

## GPU-профили sidecar

Мод запускает sidecar с `--profile auto`. Профиль выбирается в `choose_profile()` и **требует CUDA**: ≥5.5 ГБ total VRAM и ≥3.5 ГБ free — иначе sidecar падает с понятной ошибкой (тихий откат на CPU запрещён).

| Профиль | Условие |
|---|---|
| `auto` | Автовыбор: CUDA обязателен, ≥5.5 ГБ total / ≥3.5 ГБ free VRAM |
| `6gb-full-gpu` | total VRAM < 7500 МБ; LLM выгружается на GPU целиком |
| `8gb-full-gpu` | total VRAM < 11500 МБ |
| `12gb-full-gpu` | total VRAM ≥ 11500 МБ |

Выгрузка LLM проверяется по логу llama-server: `offloaded 61/61 layers`. Аргумент `cpu` не является рабочим вариантом — полный режим ожидает CUDA.

`preflight()` проверяет наличие файлов моделей: LLM — `.gguf` + `llama-server`; STT — `model.bin`, `config.json`, `tokenizer.json`; TTS — `model.safetensors`, `config.json`, `speech_tokenizer/model.safetensors`.

## Переменные окружения и запуск

- `DETECTIVE_SIDECAR_TOKEN` — обязательный bearer-токен (≥32 печатных ASCII), передаётся модом.
- `DETECTIVE_TTS_EAGER=1` — отключает CUDA-graph ускорение TTS (`faster_qwen3_tts`/`fast_subtalker`) и возвращает обычный декодер.
- Системное свойство `detective.python` задаёт интерпретатор для запуска sidecar; иначе — `python` из PATH (в режиме `python -I`).
- Аргументы launch.py: `--threads` (1..16, по умолчанию 4), `--port 0` (случайный), `--parent-pid`, `--profile`. Поля `startup_timeout`/`request_timeout` есть в `Config` (config.py), но CLI-аргументов для них нет — только через правку конфига в коде.

## Лимиты протокола (сводка)

| Лимит | Значение |
|---|---|
| Тело HTTP-запроса | 6 МиБ |
| Текст в запросах | 4000 символов |
| Вопрос игрока (`DialogueService.ask`) | 2000 символов |
| Шёпот призрака | 200 символов |
| TTS-фраза | 600 символов |
| TTS-batch | 3 фразы |
| STT-аудио | 45 секунд (лимит соблюдается на стороне мода — `DetectiveVoiceAddon.MAX_PCM_BYTES`; `protocol.py` проверяет только размер тела ≤ 6 МиБ) |
| История диалога в промпте | последние 4 реплики (deque хранит 8) |
| Факты в запросе dialogue | 64 |
| Имя NPC / строки в payload'ах | ≤64 / лимиты StreamCodec |

Часть лимитов проверяется на стороне мода (Java), а не в `protocol.py`: вопрос игрока — 2000 символов (`DialogueService`, `AskNpc`), шёпот призрака — 200 символов (`DetectiveMod`). В самом `protocol.py` дополнительно: `voice_instruct` ≤400, `npc_name` ≤120, `fact.id` ≤120, `fact.text` ≤600, `history.text` ≤1000, `persona` ≤400, `request_id` ≤128 (`[A-Za-z0-9_.:-]`), fallback-реплики ambient — ровно 2 по ≤240 символов, суммарный контекст dialogue ≤3500, эмоции — 9 значений, спикеры — 9 значений.
