# Тесты, инструменты и релиз

## Тесты Java (JUnit 5, `src/test/java/ru/detective/`)

Запуск: `./gradlew test`.

| Тест | Что проверяет |
|---|---|
| `DetectiveGameTest` | Автомат фаз: переходы, таймауты, epoch, голосование |
| `ContradictionDetectorTest` | Детектор противоречий: CLAIM/REFUTE, публикация в журнал |
| `CaseGeneratorTest` | Генерация дела: корректность фактов, отсутствие утечки истины |
| `MansionRoomTest` | Зоны особняка: `inRoom()`, границы комнат |
| `MansionGridTest` | Запечённая cell-карта: загрузка `mansion_grid.json`, A* по этажам, запрет диагоналей |
| `MansionHuntRouteTest` | Регрессия «через угол»: путь через проём, реальные лестницы, `[DET-KILL]` контракт узлов |
| `MeetingCircleTest` | Круг собрания: расстановка NPC в `great_hall` |
| `RelationshipSceneTest` | Фоновые сценки: шаблоны, cooldown |
| `DetectiveConfigTest` | `DetectiveConfig`/`GameRules`: дефолты, валидация полей |
| `DetectiveMusicTest` | Маппинг фаз на треки (`hunt` → HUNT, INVESTIGATION/MEETING/ACCUSATION → UNPLEASING) |

Всего 10 тестовых классов, 77 `@Test`.

## Тесты sidecar (pytest, `tests/sidecar/test_sidecar.py`)

Запуск: `pytest tests/sidecar/`.

Тесты выполняются **без сокетов и без загрузки моделей**:

- независимость per-model слотов (диалог не занимает TTS-слот);
- busy-ответ возвращает 429 с именем модели;
- валидация `validate_ambient` и других валидаторов `protocol.py`;
- детерминированные fallback-ответы;
- `_verify_offload_log`: проверка лога выгрузки LLM (full / incomplete / zero).

## Инструменты (`tools/`)

| Скрипт | Назначение |
|---|---|
| `package_release.py` | Сборка релиза: `release/detective/` + `detective-0.1.0-skeleton.tar.gz` с `manifest.json` (SHA-256 всех файлов, `models_external: true`, список требуемых моделей) |
| `tts_smoke.py` | Smoke-тест TTS: поднимает sidecar из `run/client/detective/runtime`, ждёт ready (до 600 с), синтезирует фразу в `tts_test.wav`. Аргументы: `[фраза] [speaker]` |
| `gen_mansion_grid.py` | Генератор запечённой cell-карты особняка `data/detective/mansion_grid.json` из `marks_raw.json` |
| `runtime/manifest.py` | Запечатывание и верификация переносимого Python-runtime: SHA-256-манифест, запрет симлинков и путей вне корня. Описывает поставку CPython 3.11.9 Windows embeddable |
| `recon/gguf_probe.py` | Чтение метаданных GGUF без загрузки тензоров |
| `recon/customvoice_probe.py` | Офлайн CPU-проверка Qwen3-TTS CustomVoice; отчёт `report.json` + WAV-пример |

## Сборка релиза — порядок

1. `./gradlew build` — собрать и протестировать мод.
2. `python tools/package_release.py` — упаковать.
3. Результат в `release/`: скелет дистрибутива + архив с манифестом. Модели (LLM/STT/TTS) в релиз **не включаются** — оператор кладёт их в `detective/runtime/models/` отдельно.

## Отладочные команды

При `debug=true` в game.json доступны `/detective skip`, `/detective phase`, `/detective debug ready`. Важно: подмена готовности ML запрещена — `debug ready` не выставляет модели готовыми. `/detective killer` (админ) показывает убийцу для тестов.

## Соглашения, полезные при разработке

- Вся асинхронная работа должна запоминать `epoch()` игры и отбрасывать результаты при его смене.
- Сетевые пакеты не должны содержать `killerId` и серверную истину.
- Новые лимиты строк добавляются в `DetectivePayloads` (Java) и `protocol.py` (Python) — держите их согласованными.
- Тихий откат CUDA → CPU недопустим: ошибки GPU должны быть явными.
- Fallback-ответы детерминированы и не пишутся в историю диалогов.
- `reports/` — диагностические артефакты (RECONNAISSANCE.md, TTS-диагностика, recon-отчёты), не часть релиза.
