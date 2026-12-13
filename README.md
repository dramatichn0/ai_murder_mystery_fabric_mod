<div align="center">

<img src="docs/images/banner.png" alt="AI Murder Mystery — голосовой AI-детектив для Minecraft" width="100%">

<br>

![Minecraft](https://img.shields.io/badge/Minecraft-26.1.2-7c3aed?style=for-the-badge&logo=minecraft&logoColor=white)
![Fabric](https://img.shields.io/badge/Fabric-Loader%20%E2%89%A5%200.20.1-a78bfa?style=for-the-badge)
![Java](https://img.shields.io/badge/Java-25-5b21b6?style=for-the-badge&logo=openjdk&logoColor=white)
![Python](https://img.shields.io/badge/Python-3.11-8b5cf6?style=for-the-badge&logo=python&logoColor=white)
![Offline](https://img.shields.io/badge/AI-100%25%20офлайн-6d28d9?style=for-the-badge)
![Tests](https://img.shields.io/badge/тесты-77%20JUnit%20%2B%2013%20pytest-4c1d95?style=for-the-badge)

**Два следователя. Восемь NPC. Один из них убийца.**
**Говори в микрофон — допрашивай голосом — вычисли лжеца.**

[Галерея](#-галерея) · [Геймплей](#-как-играть) · [Архитектура](#-архитектура) · [Установка](#-установка) · [Команды](#-команды-и-клавиши) · [Музыка](#-музыка)

</div>

---

## 🕵️ О проекте

**AI Murder Mystery** — русскоязычный кооперативный детектив внутри Minecraft (Fabric). Два игрока-следователя расследуют убийство в особняке, где живут 8 NPC, и один из них — убийца. Всё общение голосовое: игроки говорят в микрофон через **Plasmo Voice**, речь превращается в текст (**STT**), NPC отвечают через локальную **LLM** и озвучиваются локальным **TTS** — с эмоциями и субтитрами.

> 🔒 **Ключевой принцип — полный офлайн.** Ни один запрос не уходит во внешние AI API. LLM, распознавание и синтез речи работают на вашем железе через Python-sidecar, который запускается рядом с сервером Minecraft.

- **Mod id:** `detective`, версия `0.1.0`
- **Minecraft:** `26.1.2` · Fabric Loader ≥ 0.20.1 · Fabric API ≥ 0.155.3+26.1.2
- **Java:** 25 (мод) · **Python:** 3.11 (sidecar)
- **Интеграции:** Plasmo Voice ≥ 2.1.17
- **Лицензия:** All-Rights-Reserved

---

## 📸 Галерея

<table>
  <tr>
    <td width="50%"><img src="docs/images/shot-01.jpg" alt="Холл особняка"><br><sub><b>Холл особняка.</b> HUD с целью, показаниями и таймером фазы.</sub></td>
    <td width="50%"><img src="docs/images/shot-02.jpg" alt="Охота"><br><sub><b>Охота.</b> Убийца с ножом в ночном саду.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/images/shot-03.jpg" alt="NPC думает"><br><sub><b>«думает..»</b> — над NPC виден статус, пока LLM формирует ответ.</sub></td>
    <td><img src="docs/images/shot-04.jpg" alt="NPC говорит"><br><sub><b>«говорит..»</b> — реплика озвучена TTS, субтитры с цветовой полосой эмоции.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/images/shot-05.jpg" alt="Коридор"><br><sub><b>Коридоры особняка</b> с тёплым светом свечей и красными коврами.</sub></td>
    <td><img src="docs/images/shot-06.jpg" alt="Сад"><br><sub><b>Сад</b> вокруг особняка.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/images/shot-07.jpg" alt="Свет сквозь решётку"><br><sub><b>Игра света и тени</b> — тревожная детективная атмосфера.</sub></td>
    <td><img src="docs/images/shot-08.jpg" alt="Кухня"><br><sub><b>Кухня</b> — здесь лежит кухонный нож.</sub></td>
  </tr>
</table>

---

## ✨ Почему это интересно

| | |
|---|---|
| 🧠 **100 % локальный AI** | LLM, STT и TTS работают на вашем железе. Никаких облаков, подписок и отправки голоса наружу. Sidecar принудительно включает офлайн-режим AI-библиотек (`HF_HUB_OFFLINE=1` и т. д.). |
| 🎙️ **Живая голосовая игра** | NPC понимают свободную речь, а не шаблоны команд: Whisper расшифрует, LLM ответит в характере, TTS озвучит с эмоцией. |
| 🔐 **Честная интрига** | Серверная истина (`killerId`) никогда не попадает в сетевые пакеты — «подсмотреть» убийцу клиентом нельзя. Публичный журнал append-only. |
| 🧩 **Частичные знания** | Каждый NPC знает только свой срез дела. В промпт уходит лишь отфильтрованное подмножество, поэтому улики выстраиваются через допросы. |
| 🛡️ **Устойчивость к сбоям** | Если LLM недоступна, NPC отвечают детерминированными fallback-репликами, и игра не останавливается. |
| ⏱️ **Детерминированный автомат** | Все async-ответы (LLM/STT/TTS) помечаются `epoch()` и отбрасываются при смене фазы или раунда: «призрачных» реплик из прошлого раунда не бывает. |
| 🏚️ **Живой особняк** | NPC ходят по запечённой cell-карте (A* без срезания углов), встречаются попарно, чуют трупы и вскрикивают, а убийца играет роль по одному из паттернов (`BLEND_IN`, `OVERHELPFUL`, `DEFLECT`…). |
| ⚖️ **Логика, а не только диалог** | Детектор противоречий (CLAIM/REFUTE) ловит ложное алиби, а свидетели убийства (16 блоков + прямая видимость) дают прямые улики. |
| 🔪 **Секретные финалы** | Три секретные концовки, реванш-охота убийцы без таймера и «шёпот призрака» погибшего следователя. |
| ⚡ **Быстрый TTS** | CUDA-graph декодер (`faster_qwen3_tts` + `fast_subtalker`) даёт ≈15× (замер на RTX 3060). Отключается `DETECTIVE_TTS_EAGER=1`. |
| ✅ **Тесты** | 77 JUnit-тестов (автомат фаз, генерация дела, навигация, конфиги, музыка) и 13 pytest-тестов sidecar. Без сокетов и загрузки моделей. |
| 🌍 **Локализация** | Полностью ru/en, музыка по фазам, HUD с целями и таймером, до 8 субтитров с цветом эмоции. |

---

## 🎮 Как играть

### Фазы раунда

```mermaid
stateDiagram-v2
    direction LR
    [*] --> LOBBY
    LOBBY --> LOADING: /detective start
    LOADING --> INVESTIGATION
    INVESTIGATION --> MEETING
    MEETING --> ACCUSATION
    ACCUSATION --> PUNISHMENT: ошибочное изгнание
    ACCUSATION --> NO_DECISION: решения нет
    PUNISHMENT --> HUNT
    NO_DECISION --> HUNT
    HUNT --> RESULTS
    RESULTS --> [*]
```

| № | Фаза | Длительность | Что происходит |
|:-:|---|:-:|---|
| 1 | **Лобби** | — | На сервере должны быть ровно **2 игрока**. `/detective start` спавнит 8 NPC и случайно выбирает убийцу. |
| 2 | **Расследование** | 60 с | Ищите труп, опрашивайте NPC голосом (`Left Alt` — PTT) или текстом (`/detective talk`). До первого убийства жильцы говорят только «мирное». |
| 3 | **Собрание** | 20 с | Все NPC собираются в большом зале. |
| 4 | **Обвинение** | 40 с | `/detective accuse` и единогласное голосование следователей (`/detective vote` или GUI). |
| 5 | **Изгнание невиновного** `PUNISHMENT` | 20 с | Ошибочно изгнанный идёт в спальню, садится и становится неуязвимым. |
| 6 | **Не определились** `NO_DECISION` | 20 с | Нет решения — пауза на обсуждение, затем убийца выходит на охоту. |
| 7 | **Охота** `HUNT` | 60 с | Убийца преследует жертву по этажам, NPC паникуют и разбегаются. |
| 8 | **Реванш** | без таймера | После **верного** изгнания убийца становится охотником с 40 HP. Игроки получают ножи, 4 удара — победа. |
| 9 | **Итоги** | — | Невиновные побеждают, если убийца найден. Ошибки лимитированы (`mistakesAllowed`, по умолчанию 1), а убийца побеждает при пороге `killerWinThreshold` (по умолчанию 3). |

### 🎭 Секретные концовки

| Концовка | Условие |
|---|---|
| `SECRET_SAVED` — *«Вы спасли этот вечер! 🍷»* | Убийца убит ножом (4 удара), и игроки успели убить ножом хотя бы одного мирного. Показываются счётчики убийств и ошибок. Иначе это обычная `INNOCENTS_WIN`. |
| `SECRET_KILLER_AT_LARGE` — *«А кто настоящий убийца? 😈»* | Игроки ножом перебили всех мирных жителей. |
| `SECRET_DOOMED` | Оба следователя погибли. |

> 👻 Погибший следователь получает один **«шёпот призрака»** (`/detective whisper`) — короткую реплику (≤ 200 символов), которую озвучит TTS живому напарнику.

---

## 🏗 Архитектура

```mermaid
flowchart LR
    subgraph MC["⛏ Minecraft (Fabric)"]
        direction TB
        S["Java-мод · сервер<br/>автомат фаз, NPC, сеть"]
        C["Клиент мода<br/>HUD, журнал, рендер NPC"]
        V["Plasmo Voice addon<br/>приём речи"]
    end
    subgraph SC["🐍 Python-sidecar · 127.0.0.1"]
        direction TB
        STT["STT<br/>faster-whisper"]
        LLM["LLM<br/>llama.cpp"]
        TTS["TTS<br/>Qwen3-TTS"]
    end
    M[("Локальные модели<br/>detective/runtime/models")]
    C <-->|Minecraft-протокол| S
    V --> S
    S <-->|"HTTP loopback<br/>Bearer-токен"| SC
    M --> SC
```

Проект состоит из трёх частей: **Java-мод** (сервер и клиент), **Python-sidecar** (все нейросети) и **локальные модели**. Мод запускает sidecar сам и узнаёт его порт из первой строки stdout (`{"event":"listening",...}`).

### Модели

| Задача | Модель | Исполнитель |
|---|---|---|
| 🧠 LLM | `QVikhr-3-4B-Instruction-Q4_K_M.gguf` | `llama-server.exe` (llama.cpp) |
| 🎙️ STT | `faster-whisper-large-v3-turbo` | faster-whisper / CTranslate2 |
| 🔊 TTS | `Qwen3-TTS-12Hz-0.6B-CustomVoice` | `qwen_tts` (PyTorch, CUDA) |

<details>
<summary><b>Пакеты Java-мода и файлы sidecar</b></summary>

**Java-мод (`src/main/java/ru/detective/`)**

| Пакет | Назначение |
|---|---|
| `ru.detective` | `DetectiveMod`, `DetectiveCommands`, `DetectiveItems` — инициализация, тик-цикл, старт раунда, охота, концовки, команды, кухонный нож |
| `core.config` | `DetectiveConfig` — настройки игры (`game.json`) |
| `core.game` | `DetectiveGame` (автомат фаз), `GameEvent` (журнал), `GameSnapshot`, `ContradictionDetector`, `GameRules` |
| `core.casefile` | `CaseGenerator` — серверная истина и частичные знания NPC; `MansionRoom` |
| `core.npc` | `NpcProfile(s)`, `RelationshipScene`, `CorpseExclamations` |
| `network` | `DetectivePayloads` (12 пакетов), `DetectiveSync` |
| `runtime` | `SidecarProcess`, `DialogueService`, `DetectiveVoiceAddon`, `TtsPlaybackService`, `DetectiveMusic` |
| `runtime.npc` | NPC-сущности, цели поведения и навигация по особняку |

**Клиент (`src/client/java/ru/detective/client/`):** `DetectiveClient`, `DetectiveClientState`, `DetectiveJournalScreen`, `NpcChatScreen`, `DetectiveEndScreen`, `NpcHumanRenderer` и др.

**Python-sidecar (`sidecar/`):** `launch.py`, `config.py`, `server.py`, `protocol.py`, `llama.py`, `models.py`, `faster_qwen3_tts/`, `fast_subtalker.py`, `audio.py`.

</details>

<details>
<summary><b>HTTP-протокол мод ↔ sidecar</b></summary>

| Метод | Путь | Назначение |
|---|---|---|
| GET | `/health` | Готовность моделей, профиль, GPU-offload, движок TTS |
| GET | `/v1/bench` | Метрики (`/detective bench`) |
| POST | `/v1/stt` | Речь → текст (base64 PCM16, ≤ 45 с) |
| POST | `/v1/tts` | Текст → WAV PCM16 48 кГц mono (≤ 600 символов) |
| POST | `/v1/dialogue` | Реплика игрока → ответ NPC |
| POST | `/v1/ambient` | Фоновые реплики сценок (поддерживается sidecar, мод пока не вызывает) |
| POST | `/v1/heartbeat` | Пульс мода каждые 5 с (3 провала = связь потеряна) |
| POST | `/v1/shutdown` | Управляемое завершение |

Безопасность: только `127.0.0.1`, Bearer-токен 48 байт (`DETECTIVE_SIDECAR_TOKEN`), тело ≤ 6 МиБ, ≤ 8 соединений, запросы с заголовком `Origin` отклоняются, watchdog по PID родителя. Подробнее — в [docs/PROTOCOL.md](docs/PROTOCOL.md).

</details>

---

## 🚀 Установка

> 📖 Подробности — в [docs/INSTALL.md](docs/INSTALL.md). Ниже — шпаргалка: **что скачать и куда положить**.

### 1. Требования

| Компонент | Требование |
|---|---|
| ОС | **Windows** (sidecar, CUDA-пути и `llama-server.exe` рассчитаны на Windows) |
| GPU | NVIDIA с **CUDA**: не менее **5,5 ГБ** видеопамяти всего и **3,5 ГБ** свободной. Это обязательно: тихого отката на CPU нет |
| Java | 25 (сборка и запуск мода) |
| Python | 3.11 (sidecar) |
| Minecraft | 26.1.2 · Fabric Loader ≥ 0.20.1 · Fabric API ≥ 0.155.3+26.1.2 |
| Plasmo Voice | ≥ 2.1.17 |
| Игроки | Ровно 2 следователя |

### 2. Моды Minecraft

Положите в `mods/` сервера **и** клиентов:

| Мод | Версия | Скачать |
|---|---|---|
| Fabric Loader | ≥ 0.20.1 | [fabricmc.net](https://fabricmc.net/use/installer/) |
| Fabric API | ≥ 0.155.3+26.1.2 | [Modrinth](https://modrinth.com/mod/fabric-api) |
| Plasmo Voice | ≥ 2.1.17 | [Modrinth](https://modrinth.com/plugin/plasmo-voice) |
| **AI Murder Mystery** | 0.1.0 | `build/libs/*.jar` после `./gradlew build` |

```bash
./gradlew build        # jar + тесты → build/libs/
./gradlew runClient    # клиент для разработки (run/client)
```

> Plasmo API по умолчанию берётся из локального `plasmovoice-fabric-26.1-2.1.17.jar` в корне репозитория. Чтобы взять из Maven: `./gradlew build -PplasmoApiFromMaven=true`.

### 3. Папка `runtime` для AI 🧠

Мод ищет `<папка игры>/detective/runtime/`. Нужно положить туда **sidecar**, **модели** и **llama-server**:

```text
<папка игры / сервера>
├── mods/
│   ├── fabric-api-*.jar
│   ├── plasmovoice-*.jar
│   └── detective-0.1.0.jar
└── detective/
    ├── config/
    │   ├── game.json                 # создаётся при первом запуске
    │   └── npcs.json                 # создаётся при первом запуске
    └── runtime/
        ├── sidecar/                  # содержимое папки sidecar/ из репозитория
        ├── models/
        │   ├── QVikhr-3-4B-Instruction-Q4_K_M.gguf          # LLM
        │   ├── faster-whisper-large-v3-turbo/               # STT
        │   │   ├── model.bin
        │   │   ├── config.json
        │   │   └── tokenizer.json
        │   └── Qwen3-TTS-12Hz-0.6B-CustomVoice/             # TTS
        │       ├── model.safetensors
        │       ├── config.json
        │       └── speech_tokenizer/model.safetensors
        └── bin/
            └── llama-server.exe      # llama.cpp, CUDA-сборка
```

> При `./gradlew runClient` и `runServer` папка `sidecar/` копируется в `run/*/detective/runtime/sidecar` автоматически (задачи `syncSidecar` / `syncSidecarServer`).

Если нет `sidecar/launch.py` или моделей, мод стартует в **деградировавшем текстовом режиме**: игра работает, но без AI.

### 4. Модели нейросетей: что и откуда качать

Модели качаются **один раз**, дальше интернет игре не нужен. В релиз они **не входят** (`models_external: true`).

| Что | Модель | Откуда | Куда положить |
|---|---|---|---|
| 🧠 LLM | `QVikhr-3-4B-Instruction-Q4_K_M.gguf` | [Vikhrmodels/QVikhr-3-4B-Instruction-GGUF](https://huggingface.co/Vikhrmodels/QVikhr-3-4B-Instruction-GGUF) | `detective/runtime/models/` |
| 🎙️ STT | `faster-whisper-large-v3-turbo` | [mobiuslabsgmbh/faster-whisper-large-v3-turbo](https://huggingface.co/mobiuslabsgmbh/faster-whisper-large-v3-turbo) | `detective/runtime/models/faster-whisper-large-v3-turbo/` |
| 🔊 TTS | `Qwen3-TTS-12Hz-0.6B-CustomVoice` | [Qwen/Qwen3-TTS-12Hz-0.6B-CustomVoice](https://huggingface.co/Qwen/Qwen3-TTS-12Hz-0.6B-CustomVoice) (≈ 2,5 ГБ) | `detective/runtime/models/Qwen3-TTS-12Hz-0.6B-CustomVoice/` |
| ⚙️ llama.cpp | `llama-server.exe` (CUDA-сборка) | [релизы llama.cpp](https://github.com/ggml-org/llama.cpp/releases) | `detective/runtime/bin/` |

```bash
pip install -U "huggingface_hub[cli]"

huggingface-cli download Qwen/Qwen3-TTS-12Hz-0.6B-CustomVoice \
  --local-dir detective/runtime/models/Qwen3-TTS-12Hz-0.6B-CustomVoice

huggingface-cli download mobiuslabsgmbh/faster-whisper-large-v3-turbo \
  --local-dir detective/runtime/models/faster-whisper-large-v3-turbo

huggingface-cli download Vikhrmodels/QVikhr-3-4B-Instruction-GGUF \
  --include "*Q4_K_M*" --local-dir detective/runtime/models
```

> ⚠️ Файл LLM должен называться ровно `QVikhr-3-4B-Instruction-Q4_K_M.gguf`. Если после скачивания имя другое, переименуйте.
> Sidecar при старте проверяет, что CUDA работает и все слои LLM выгружены на GPU (`offloaded 61/61 layers`). Если нет, вы получите явную ошибку, а не тихий откат на CPU.

### 5. Python-зависимости sidecar

Нужен **Python 3.11** со следующими пакетами: `torch` (**CUDA-сборка**), `faster_whisper`, `qwen_tts`, `transformers`, `numpy`.

Sidecar запускается в изолированном режиме `python -I`. Свой интерпретатор можно указать системным свойством `detective.python`, иначе берётся `python` из `PATH`. Переносимую поставку CPython 3.11.9 (Windows embeddable) описывает `tools/runtime/manifest.py`.

### 6. Первый запуск

1. Положите `detective-0.1.0.jar` в `mods/` вместе с Fabric API и Plasmo Voice.
2. Запустите сервер или клиент. Sidecar мод запустит сам, а `/health` опрашивается до 10 минут, пока не загрузятся все три модели.
3. Зайдите **двумя** игроками.
4. Проверьте голосовой конвейер: `/detective voicetest`.
5. Стартуйте раунд: `/detective start`.
6. Говорите с NPC: удерживайте PTT (`Left Alt`) рядом с NPC, либо ПКМ по NPC и текстовый вопрос, либо `/detective talk <npc> <вопрос>`.

### 🩺 Если что-то не работает

| Симптом | Куда смотреть |
|---|---|
| NPC отвечают «Мне об этом ничего не известно.» | Sidecar не запустился или LLM недоступна. Смотрите `detective/runtime/sidecar.log` и `/detective bench` |
| Нет субтитров на речь | Фаза не `INVESTIGATION`, игрок мёртв или Plasmo Voice не загружен |
| Ошибка CUDA при старте sidecar | Так задумано: CPU-откат запрещён. Проверьте драйвер NVIDIA и CUDA-сборку llama.cpp |
| `429 busy` в логе | TTS-слот занят, это нормально, мод повторит запрос в течение 8 с |
| `game.json` не применяется | В файле ошибка JSON. Он не перезаписывается автоматически, поправьте вручную и выполните `/detective reload` |

Проверка TTS без Minecraft: `python tools/tts_smoke.py "Привет, следователь" serena` (результат в `tts_test.wav`).

---

## ⌨️ Команды и клавиши

| Клавиша | Действие |
|---|---|
| `J` | Журнал расследования |
| `ПКМ` на NPC | Диалог (в фазе расследования) |
| `Left Alt` | Push-to-talk (PTT Plasmo Voice, по умолчанию) |

| Команда | Описание | Права |
|---|---|---|
| `/detective` | Текущий статус игры | все |
| `/detective talk <npc> <вопрос>` | Задать вопрос NPC текстом | все |
| `/detective journal` | Открыть журнал | все |
| `/detective accuse` | Выдвинуть обвинение | все |
| `/detective vote <npc\|abstain>` | Проголосовать (единогласно — изгнание) | все |
| `/detective whisper <цель> <текст>` | Шёпот призрака (1 заряд, ≤ 200 символов) | все |
| `/detective start` / `stop` | Запустить / остановить раунд | гейммастер |
| `/detective reload` | Перечитать конфиги (только в LOBBY) | гейммастер |
| `/detective bench` | Метрики sidecar | гейммастер |
| `/detective voicetest` | Проверка голосового конвейера | гейммастер |
| `/detective knife` | Выдать кухонный нож | гейммастер |
| `/detective killer` | Показать убийцу (**только для тестов**) | гейммастер |
| `/detective skip`, `phase <n>`, `debug` | Отладка (`skip`/`phase` — только при `debug=true`) | гейммастер |

---

## ⚙️ Конфигурация

### `detective/config/game.json`

Создаётся при первом запуске. Битый файл **не перезаписывается**: мод сообщит об ошибке, исправьте вручную и выполните `/detective reload` (только в `LOBBY`). Недостающие ключи добираются из значений по умолчанию.

| Поле | По умолчанию | Описание |
|---|:-:|---|
| `investigationSeconds` | 60 | Длительность расследования |
| `huntSeconds` | 60 | Длительность охоты |
| `accusationTimeoutSeconds` | 40 | Таймаут обвинения |
| `punishmentSeconds` | 20 | Длительность фазы изгнания невиновного |
| `mistakesAllowed` | 1 | Допустимое число ошибочных изгнаний |
| `huntBudget` | 1 | Сколько раз убийца может атаковать за охоту |
| `killerWinThreshold` | 3 | Порог победы убийцы |
| `npcCount` | 8 | Число NPC в раунде (2–32) |
| `debug` | false | Включает `/detective skip \| phase \| debug ready` |
| `transcriptionActionbar` | true | Транскрипт речи в actionbar |
| `ghostWhisperUses` | 1 | Зарядов шёпота у погибшего следователя |

> Радиус субтитров (24 блока), правила прямой видимости, громкость музыки и выбор GPU-профиля заданы в коде и через `game.json` не настраиваются.

### `detective/config/npcs.json`

Создаётся с 8 жильцами: **Анна Миронова, Борис Лавров, Вера Соколова, Григорий Волков, Дарья Белова, Егор Климов, Жанна Орлова, Захар Мельник**. Можно держать от 1 до 32 профилей.

| Поле | Ограничение |
|---|---|
| `id` | `[a-z0-9_]{1,32}`, уникальный |
| `name` | до 64 символов |
| `persona` | до 400 символов; профессия берётся из первой фразы |
| `speaker` | голос Qwen CustomVoice: `aiden, dylan, eric, ono_anna, ryan, serena, sohee, uncle_fu, vivian` |
| `relationships` | отношения к другим NPC, от −100 до 100 |

### GPU-профили sidecar

Мод запускает sidecar с `--profile auto`. Выбранный профиль **требует CUDA**.

| Профиль | Условие |
|---|---|
| `6gb-full-gpu` | видеопамяти меньше 7500 МБ, LLM целиком на GPU |
| `8gb-full-gpu` | меньше 11500 МБ |
| `12gb-full-gpu` | 11500 МБ и больше |

Остальные поля, переменные окружения (`DETECTIVE_SIDECAR_TOKEN`, `DETECTIVE_TTS_EAGER=1`) и лимиты протокола описаны в [docs/CONFIG.md](docs/CONFIG.md) и [docs/PROTOCOL.md](docs/PROTOCOL.md).

---

## 🧪 Тесты и сборка релиза

```bash
./gradlew test            # 77 JUnit-тестов (10 классов)
pytest tests/sidecar/     # 13 pytest-тестов sidecar (без сокетов и загрузки моделей)
```

```bash
./gradlew build                     # собрать и протестировать мод
python tools/package_release.py     # release/detective/ + detective-0.1.0-skeleton.tar.gz с manifest.json (SHA-256)
```

Модели в релиз не включаются: оператор кладёт их в `detective/runtime/models/` отдельно. Подробнее — в [docs/CONTRIBUTING.md](docs/CONTRIBUTING.md).

---

## 🎵 Музыка

<table>
  <tr>
    <td width="200" align="center"><a href="https://t.me/volottttt"><img src="docs/images/music-volottttt.png" width="180" alt="volottttt"></a></td>
    <td>
      <b>Музыку для игры создал <a href="https://t.me/volottttt">volottttt</a>, он же помогал команде.</b><br><br>
      Огромное спасибо!<br><br>
      <a href="https://t.me/volottttt"><img src="https://img.shields.io/badge/Telegram-volottttt-7c3aed?style=for-the-badge&logo=telegram&logoColor=white" alt="Telegram"></a>
    </td>
  </tr>
</table>

---

## 📁 Структура репозитория

```text
├── src/main/java/ru/detective/     # серверная часть мода
├── src/client/java/ru/detective/   # клиентская часть
├── src/test/java/ru/detective/     # JUnit 5 (10 классов, 77 тестов)
├── sidecar/                        # Python-sidecar (LLM / STT / TTS)
├── tests/sidecar/                  # pytest-тесты sidecar
├── tools/                          # gen_mansion_grid.py, package_release.py, tts_smoke.py, recon/
├── reports/                        # диагностические отчёты (не часть релиза)
├── docs/                           # документация и изображения
└── build.gradle, gradle.properties # сборка; метаданные — src/main/resources/fabric.mod.json
```

## 📚 Документация

[INSTALL](docs/INSTALL.md) · [ARCHITECTURE](docs/ARCHITECTURE.md) · [CONFIG](docs/CONFIG.md) · [PROTOCOL](docs/PROTOCOL.md) · [CONTRIBUTING](docs/CONTRIBUTING.md)

---

## 📄 Лицензия

All-Rights-Reserved.

<div align="center"><sub>Сделано с 🖤 и фиолетовым светом. Никакие ваши слова не покидают ваш компьютер.</sub></div>
