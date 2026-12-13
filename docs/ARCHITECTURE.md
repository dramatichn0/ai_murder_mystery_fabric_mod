# Архитектура

Этот документ описывает устройство проекта «Детектив» на уровне компонентов, потоков данных и решений.

## 1. Обзор

```
┌────────────────────────────────────────────────────────────────────┐
│ Minecraft Dedicated Server (Fabric 26.1.2)                         │
│                                                                    │
│  DetectiveMod (main entrypoint)                                    │
│   ├── DetectiveCommands        /detective ...                      │
│   ├── DetectiveGame            автомат фаз                          │
│   ├── CaseGenerator            истина + частичные знания            │
│   ├── NpcSpawner / MeetingScheduler / Goals                        │
│   ├── DetectiveSync            рассылка пакетов клиенту             │
│   ├── DetectiveVoiceAddon      Plasmo Voice: приём речи             │
│   ├── DialogueService          запросы к LLM                        │
│   ├── TtsPlaybackService       очередь озвучки                      │
│   └── SidecarProcess           владение Python-процессом            │
└──────────────┬─────────────────────────────┬───────────────────────┘
               │ HTTP loopback               │ Minecraft-пакеты
               ▼                             ▼
┌──────────────────────────┐   ┌─────────────────────────────────────┐
│ Python-sidecar           │   │ Клиент мода                          │
│ llama-server (LLM)       │   │ HUD, журнал, экраны диалогов,        │
│ faster-whisper (STT)     │   │ рендер NPC, субтитры                 │
│ qwen-tts (TTS)           │   │                                     │
└──────────────────────────┘   └─────────────────────────────────────┘
```

Три процесса: сервер Minecraft (Java), клиент Minecraft (Java) и sidecar (Python, с дочерним `llama-server.exe`). Мод и sidecar общаются по HTTP на 127.0.0.1 с bearer-токеном.

## 2. Автомат фаз — `DetectiveGame`

Единственный источник правды о состоянии игры. Ключевые свойства:

- **Поток-владелец.** Все мутации происходят в серверном тик-цикле (`DetectiveMod` вызывает `tick()`). Асинхронные колбэки (ответы sidecar) не мутируют состояние напрямую — они планируют действия.
- **Монотонное время.** Длительности измеряются в наносекундах монотонных часов, а не в тиках, чтобы таймауты не зависели от просадок TPS.
- **Epoch.** Каждый переход фазы/раунда увеличивает `epoch()`. Асинхронная работа обязана запомнить epoch при старте и отбросить результат, если epoch изменился. Это исключает «призрачные» ответы из прошлого раунда.
- **Фазы:**

| Фаза | Длительность (по умолчанию) | Что происходит |
|---|---|---|
| `LOBBY` | — | Ожидание 2 игроков и `/detective start` |
| `LOADING` | — | Генерация дела, спавн NPC |
| `INVESTIGATION` | 60 с | Опрос NPC голосом/текстом, сбор журнала |
| `MEETING` | 20 с | Все NPC собираются в `great_hall` |
| `ACCUSATION` | 40 с | Обвинение + голосование (единогласно — изгнание) |
| `PUNISHMENT` | 20 с | Изгнан невиновный: запирается в спальне, упрекает следователей (`PUNISHMENT_LINES`) |
| `NO_DECISION` | 20 с | Нет решения по таймауту: пауза на обсуждение, затем охота |
| `HUNT` | 60 с | Охота убийцы после ошибочного изгнания |
| `RESULTS` | — | Итоги раунда, `GameOutcome` |

Основные методы: `start`, `ready`, `tick`, `requestAccusation`, `vote`/`abstain`, `captureInvestigator`, `killNpcDuringHunt`, `recordPublicEvent`, `recordNpcKillLocation`, `skipPhase`, `forcePhase`, `snapshot()`.

- **`GameEvent`** — append-only публичный журнал. Факт убийства, показания NPC, изгнание, противоречия — всё попадает сюда. Событие `KILLER_REVEALED` фиксирует раскрытие, но не пишет ID убийцы.
- **`GameSnapshot`** — иммутабельный срез (фаза, таймер, ростер, журнал), который сериализуется в клиентские пакеты.
- **`GameOutcome`** — `INNOCENTS_WIN`, `KILLER_WIN`, `NO_DECISION`, а также три секретных исхода: `SECRET_KILLER_AT_LARGE`, `SECRET_SAVED`, `SECRET_DOOMED` (см. §3.2).

## 3. Дело — `CaseGenerator` и `CaseFile`

`CaseGenerator.create()` генерирует:

- **Серверную истину** (`truthFactIds`) — полная картина преступления. Хранится только на сервере, никогда не сериализуется в сеть.
- **Частичные знания NPC** — факты с префиксами:
  - `case:*` (`case:event`, `case:time`) — общие факты дела;
  - `meeting:*` (`meeting:<id>`, `meeting:cover`) — кто с кем встречался, прикрытие;
  - `presence:*` — где кто был;
  - `observation:killer:*` — наблюдения, позволяющие вычислить убийцу;
  - `alibi:*` — алиби (у убийцы — заведомо ложное);
  - `witness:*` — свидетельство очевидца;
  - `self:*`, `opinion:*` (`opinion:innocent`, `opinion:<npc>:<target>`), `relationship:*` — самовосприятие, мнения, отношения.
- **`KillerPattern`** — паттерн поведения убийцы для охоты: `Behavior` ∈ {BLEND_IN, AVOID_WITNESS, OVERHELPFUL, DEFLECT, MINIMAL, CALM}, ложное алиби `BORROWED_ALIBI`.

В `POST /v1/dialogue` уходит только `allowed_facts` — подмножество знаний конкретного NPC, отфильтрованное от истины.

- **Предметы.** `DetectiveItems.KITCHEN_KNIFE` (`detective:kitchen_knife`, stack 1) — см. §3.2.

## 3.1 Обвинение и голосование

`/detective accuse` (без аргументов) выдвигает обвинение, `/detective vote <npc|abstain>` — голос; изгнание только при единогласном решении, изгнание убийцы завершает партию `INNOCENTS_WIN`. Последствия изгнания в мире определяются по событию `NPC_EXILED` из журнала. GUI-голосование (пакеты `KickVote`/`KickVotes`, счётчики 0..2) синхронизировано с авторитетным `game.vote` и сбрасывается на HUNT/NO_DECISION/RESULTS.

## 3.2 Секретные концовки и нож

`SecretEnding(outcome, kills, mistakes)` — пакет `detective:secret_ending`, на клиенте открывает `DetectiveEndScreen` (чёрный экран с текстом):

- **`SECRET_SAVED`** — убийца убит ножом (4 удара, у него 40 HP) и игроки уже убили ножом хотя бы одного мирного жителя (`playerNpcKills > 0`): «Вы спасли этот вечер! 🍷». Иначе — обычная `INNOCENTS_WIN`.
- **`SECRET_KILLER_AT_LARGE`** — игроки ножом перебили всех мирных жителей: «А кто настоящий убийца? 😈».
- **`SECRET_DOOMED`** — оба следователя погибли.

**Кухонный нож** `detective:kitchen_knife` (`DetectiveItems.KITCHEN_KNIFE`, stack 1) — персональное оружие: при охоте его держит убийца (`drawKnifeForHunt`), после обвинения ножи выдаются игрокам в инвентарь, а `ItemEntity` подбрасывается на кухне как улика-подсказка (`spawnHuntKnife`). Удар ножом по мирному NPC убивает его (труп + событие). Выдаётся командой `/detective knife` (админ).

## 3.3 Детектор противоречий — `ContradictionDetector`

Сервер сопоставляет заявленное алиби (CLAIM — «я был с X») с опровержением названного свидетеля (REFUTE — «X не подходил ко мне») и публикует противоречие в журнал (`reportContradiction`) — основной логический инструмент против лжи убийцы.

## 3.4 Мир до первого убийства

Пока труп не обнаружен (`firstMurderHappened == false`), криминальные факты (`public:crime`, `public:lead:*`, `case:event`, `case:time`) не выдаются NPC и не записываются в журнал (`revealCrimeFacts`). Вопросы-знакомства («ты кто», «привет») маршрутизируются в smalltalk (только `self:*`/`smalltalk:*` факты), тематические вопросы («с кем», «подозрева», «видел/где был», отношенческие) фильтруют выдачу фактов по ключевым словам.

## 3.5 Свидетели убийства

NPC в радиусе 16 блоков с прямой видимостью убийства становятся свидетелями (`WITNESS`): «N видел(а) убийство в комнате» — прямая улика в их частичных знаниях.

## 4. NPC

- **`NpcHumanEntity`** — `PathfinderMob`, `EntityType detective:npc_human`. Synched data: `DATA_PROFILE_ID`, `DATA_DEAD_POSE`, `DATA_CORPSE_FOUND`. Goals (по приоритетам): `GatherMeetingGoal`/`FleeRoomsGoal`/`KillerEscapeGoal`/`ExileBedroomGoal` (0), `FloatGoal` (1), `KillerHuntGoal` (2), `CorpseReactionGoal` (3), `NpcDateGoal` (4), `LookAtPlayerGoal` (5), `RandomLookAround` (6). Умеет открывать двери; профиль сохраняется в NBT (`DetectiveProfileId`).
- **`NpcSpawner`** — расставляет NPC по комнатам особняка через теги `detective:npc:<id>`.
- **Навигация.** `MansionPathfinder` — единая точка построения маршрутов по запечённой cell-карте `data/detective/mansion_grid.json` (источник — `tools/marks_raw.json`, генератор `tools/gen_mansion_grid.py`). `MansionGrid` грузит зоны `surf`/`proem`/`stairs`; `MansionCellPath` строит A* строго по реальным блокам: проёмы проходятся по середине, лестницы — «ступенька за ступенькой», углы не срезаются. `MansionNavigationController` (подключён через `NpcHumanEntity.createNavigation`) запрещает `canCutCorner`/`canMoveDirectly`, поэтому боты не режут углы и не упираются в стены. Охотник строит маршрут до жертвы по тем же клеткам через `moveTo(Path)`. `GatherMeetingGoal` (MEETING) ведёт NPC по кругу радиуса 3 от центра зала (`MeetingCircle`). Скорость NPC: базовый атрибут `MOVEMENT_SPEED=0.28`; охотник использует множитель `KillerHuntGoal.HUNT_SPEED=1.1` к скорости перемещения. Жертва перестаёт разбегаться, когда убийца рядом (≤8 блоков).
- **`NpcMeetingScheduler`** — попарные встречи NPC: резервирование точек (свободные слоты в 2–4 блоках в одной комнате), дистанция прибытия (`ARRIVAL_DISTANCE_SQR=9`), таймаут 20 с; назначение хранится на сущности (`assignDate`/`clearDateAssignment`).
- **`RelationshipScene`** — фоновые двухрепличные сценки (cooldown 10 с), отыгрываются локальными шаблонами и чатом (эндпоинт `/v1/ambient` в sidecar поддерживается, но модом в текущей версии не вызывается). Дельты реплик меняют живые отношения (`liveRelations`, −100..100); до первого убийства допускаются только позитивные дельты (`RelationshipEvent.delta() >= 0`). События SOCIAL попадают в журнал; `completeNpcMeeting` — встречи без наблюдателя тоже меняют репутацию.
- **Реакция на трупы** (`CorpseReactionGoal`, приоритет 3, фазы INVESTIGATION и HUNT) — NPC «чует» труп (`isDeadPose`) в радиусе 24 блока, подходит на ~3 блока, останавливается (`stopInPlace`) 3 секунды и выдаёт один вскрик из `CorpseExclamations` (статус + чат + TTS). Кулдаун — «строго один раз на пару нашедший–труп» (`markCorpseReaction`). Убийца не реагирует.
- **Охота** (`KillerHuntGoal`) — убийца преследует жертву-игрока: приоритет цели по kick-голосам, prey-lock 45 с, фильтр этажа (`sameFloor`, ±2.25 Y), контактное убийство ≤2 блока (≤1.5 без LOS) при условии `swungRecently`. Захват игрока — 3 с контакта ≤3 блоков: жертва переводится в спектатор с Alert «СМЕРТЬ / Теперь вы призрак!». После убийства убийца уходит в случайную комнату на 5 с (`KillerEscapeGoal`). Жертва перестаёт разбегаться при убийце ≤8 блоков. После **верного** изгнания убийца становится охотником без таймера: 40 HP, уязвим — реванш до его смерти или гибели обоих следователей (см. §3.2).
- **Изгнание** — по событию `NPC_EXILED` из журнала (работает и для UI-голосования). Изгнанный NPC **идёт** в спальню навигацией (`ExileBedroomGoal`), садится (поза SITTING), получает неуязвимость только по прибытии (`sitDown`) и не может быть убит (`AttackEntityCallback` блокирует удар).
- **Профили** — `NpcProfiles.loadOrCreate()` создаёт дефолтных 8 жильцов в `detective/config/npcs.json` (от 1 до 32, уникальные ID). Спикеры TTS — 9 голосов Qwen CustomVoice (`aiden, dylan, eric, ono_anna, ryan, serena, sohee, uncle_fu, vivian`).

## 5. Голосовой конвейер

### Приём речи — `DetectiveVoiceAddon`

Plasmo addon (`@Addon(id="detective_voice")`) подписан на `PlayerSpeakEvent` / `PlayerSpeakEndEvent`:

1. Свой stateful Opus-декодер на каждого игрока → PCM16 mono 48 кГц.
2. Буфер ограничен 45 с (`MAX_PCM_BYTES = 48000*2*45`).
3. Фраза завершается по паузе > 800 мс (`MAX_GAP_MS`) или по концу speech.
4. STT выполняется **только в фазе INVESTIGATION** и только для живых следователей.
5. Результат: если игрок в радиусе 24 блоков от NPC — уходит в `DialogueService`; иначе текстовая реплика в чат.

### Диалог — `DialogueService`

- История per `npcId:playerId` (ограниченный deque; в промпт идут последние 4 реплики, roles `user/assistant`).
- Pool из 2 потоков `detective-dialogue`.
- Перед отправкой: проверка `epoch`, живости игрока/NPC, фаза INVESTIGATION.
- Запрос `POST /v1/dialogue` с `text, npc_name, persona, allowed_facts, history, request_id`.
- Ответ: субтитры всем игрокам в 24 блоках; показания через `recordTestimony` попадают в журнал.
- Fallback: при недоступности LLM NPC говорит «Мне об этом ничего не известно.» (fallback-ответ в историю не пишется).

### Озвучка — `TtsPlaybackService`

- **Единственный FIFO-исполнитель** `detective-tts-worker`: у sidecar один TTS-слот, параллельные запросы получают 429.
- Retry-окно 8 с с шагом 250 мс на busy-ответы.
- Создаёт Plasmo source line `detective_npc`; `speak`, `speakBatch` (≤3), `speakSentences` (весь ответ одной фразой ≤600 символов), `speakDirect` (шёпот призрака: спикер `serena`, эмоция `sad`).
- Колбэки `onPlaybackStart`/`onPlaybackEnd` переключают статус NPC «говорит..».
- WAV строго PCM16 / 48 кГц / mono.

## 6. Sidecar

### Запуск и жизненный цикл — `SidecarProcess`

1. Мод ищет `<gamedir>/detective/runtime/{sidecar/launch.py, models/QVikhr-3-4B-Instruction-Q4_K_M.gguf, bin/llama-server.exe}` → `isConfigured()`. Если файлов нет — деградировавший текстовый режим без AI.
2. Запуск: `python -I launch.py --models-root <abs> --llama-server <abs> --parent-pid <pid> --profile auto` + переменная `DETECTIVE_SIDECAR_TOKEN` (48 случайных байт).
3. **Первая строка stdout** — JSON-объявление `{"event":"listening","protocol":1,"host":"127.0.0.1","port":N}`.
4. `pollHealth()` — опрос `GET /health` до 10 минут (модели грузятся долго).
5. Heartbeat `POST /v1/heartbeat` каждые 5 с; 3 провала подряд → связь потеряна.
6. Лог sidecar: `detective/runtime/sidecar.log`.

### Профили железа — `config.py`

`choose_profile()` требует CUDA и: ≥5.5 ГБ total VRAM / ≥3.5 ГБ free. Профили `6gb-full-gpu`, `8gb-full-gpu`, `12gb-full-gpu` выгружают LLM целиком на GPU (`offloaded 61/61 layers` проверяется по логу llama-server). Тихий откат на CPU запрещён — при проблемах с CUDA sidecar падает с понятной ошибкой.

### Сервер — `server.py`

- Stdlib `ThreadingHTTPServer`, HTTP/1.0, connection close (простота и предсказуемость важнее производительности).
- Только 127.0.0.1, максимум 8 соединений.
- Bearer-токен через `secrets.compare_digest`; запросы с заголовком `Origin` отклоняются (защита от браузера).
- Тело ≤6 МиБ, chunked не поддерживается.
- **Per-model слоты** (semaphores): три независимых слота `stt`/`tts`/`llm` — диалог не блокирует TTS и наоборот; при занятом слоте — 429 `busy` с именем модели (после 2 с ожидания захвата).
- Прогрев LLM и TTS выполняется в фоне (`warmup`); watchdog: смерть родителя или heartbeat >120 с → завершение.
- Метрики: только фактические запросы (counts, times_ms), отдаются `/v1/bench`.
- Watchdog по `--parent-pid`: если Java-процесс умер — sidecar завершается.

### Ускорение TTS

Пакет `faster_qwen3_tts/` (основной путь, `FasterQwen3TTS.from_pretrained`, `fast_engine=True`) + `fast_subtalker.py` заменяют вложенный HF `generate` на CUDA-graph декодер — ~15× ускорение (замер на RTX 3060). Отключается переменной `DETECTIVE_TTS_EAGER=1` (обычный eager-декодер). KV-кэш сбрасывается перед каждым `replay()`.

## 7. Сеть мода — `DetectivePayloads`

Custom-пакеты `detective:*` (12 типов): `subtitle`, `npc_state`, `phase`, `open_journal`, `journal`, `roster`, `alert`, `ask_npc`, `kick_vote`, `kick_votes`, `journal_request`, `secret_ending`. StreamCodec'и с жёсткими лимитами строк (имя ≤64, реплика ≤600 и т.д.). `DetectiveSync.tick` рассылает фазу, ростер и журнал; при финале — `SecretEnding` (см. §3.2). `CaseFile.killerId` и серверная истина в пакетах не участвуют.

## 8. Клиент

- `DetectiveClient` — регистрация клавиш (`J` — журнал), HUD-панель фазы с целями и полосой таймера (локальный обратный отсчёт), до 8 субтитров с цветовой полосой эмоции, чтение PTT-клавиши Plasmo (из живого конфига Plasmo), `emotionColor` для цветовых кодов эмоций в субтитрах.
- `DetectiveJournalScreen` — журнал с вкладками (ЖУРНАЛ/ЦЕЛИ/ОБВИНЕНИЕ); `NpcChatScreen` — текстовый ввод вопросов.
- `NpcHumanRenderer`/`NpcHumanModel`/`NpcSkinLibrary` — NPC рендерятся моделью игрока со скинами; `NpcDiedModel` — поза трупа. Имя (скрывается в фазе охоты — `shouldShowName()` возвращает `!isChaseActive()`) и статус-реплика рисуются ванильным `SubmitNodeCollector.submitNameTag` в `NpcHumanRenderer` — это гарантирует корректный billboard и положение над головой.
- `DetectiveClientState` — клиентский кэш: субтитры (до 8 на NPC), журнал (до 128 записей, принимаются только публичные), ростер, счётчики kick-голосов, фаза с локальным обратным отсчётом секунд, alert (6 с, гром при «murder»). Роли на клиенте не хранятся. HUD также рисует подсказки клавиш (`drawHints`) и затемнение экрана в фазе охоты.
- `DetectiveEndScreen` — экран секретных концовок (пакет `secret_ending`, см. §3.2).
- `DetectiveMusic` — подменяет ванильную музыку: фаза HUNT — трек `music.hunt`, фазы INVESTIGATION/MEETING/ACCUSATION — `music.unpleasing`; при переходе мир→охота звучит гром `music.transition` (`DetectiveMusic.playThunder`). Файлы: `hunting_final.ogg`, `unpleasing_final.ogg`, `thunder_transition.ogg` (`sounds.json`, `stream=true`).
- Заготовленные реплики NPC в чате (`PUNISHMENT_LINES`, `RelationshipEvent`, ответы допроса) получают серый префикс локации `[кухня]`, вычисляемый на сервере через `MansionRoom.chatNameAt`; TTS, субтитры и журнал содержат чистый текст.
