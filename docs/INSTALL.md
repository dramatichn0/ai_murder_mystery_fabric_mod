# Установка и запуск

## Состав окружения

| Компонент | Требование |
|---|---|
| Java | 25 (для сборки и запуска мода) |
| Python | 3.11 (sidecar; pycache в репозитории собран под 3.11) |
| GPU | NVIDIA CUDA, ≥5.5 ГБ total VRAM, ≥3.5 ГБ free — **обязательно** для полного режима (тихий откат на CPU запрещён) |
| Minecraft | 26.1.2 + Fabric Loader ≥0.20.1 + Fabric API ≥0.155.3+26.1.2 |
| Plasmo Voice | ≥ 2.1.17 |
| ОС | Windows (sidecar рассчитан на Windows; CUDA-пути и llama-server.exe под Windows) |

## 1. Сборка мода

```bash
./gradlew build          # jar + тесты
./gradlew runClient      # клиент для разработки (runDir run/client)
./gradlew test           # только JUnit-тесты
```

Сборка использует Gradle wrapper и Fabric Loom (source sets `main` + `client`). Задачи `syncSidecar`/`syncSidecarServer` синхронизируют каталог `sidecar/` в `run/*/detective/runtime/sidecar` перед `runClient`/`runServer`/`build`. Plasmo API по умолчанию берётся из локального jar `plasmovoice-fabric-26.1-2.1.17.jar` в корне репозитория; чтобы брать из Maven — `./gradlew build -PplasmoApiFromMaven=true`.

Готовый jar — в `build/libs/`.

## 2. Подготовка runtime для AI

Мод при старте сервера ищет каталог `<gamedir>/detective/runtime/` (по умолчанию `run/client/detective/runtime/` или каталог сервера). Структура:

```
<gamedir>/detective/runtime/
├── sidecar/          # содержимое каталога sidecar/ из репозитория
├── models/
│   ├── QVikhr-3-4B-Instruction-Q4_K_M.gguf        # LLM
│   └── Qwen3-TTS-12Hz-0.6B-CustomVoice/           # TTS
│       ├── model.safetensors
│       ├── config.json
│       └── speech_tokenizer/model.safetensors
│   # плюс faster-whisper-large-v3-turbo (CTranslate2)
└── bin/
    ├── llama-server.exe        # llama.cpp (CUDA-сборка)
    ├── cudart64_*.dll          # CUDA DLL рядом с exe
    ├── cublas64_*.dll
    └── cudnn*.dll
```

Если хотя бы `sidecar/launch.py` или модели отсутствуют, мод стартует в **деградировавшем текстовом режиме** (игра работает, AI нет).

## 3. Python-зависимости sidecar

Нужен Python 3.11 с пакетами: `torch` (CUDA-сборка), `faster_whisper`, `qwen_tts`, `transformers`, `numpy`.

Sidecar запускается в изолированном режиме `python -I`. Путь к интерпретатору можно задать системным свойством `detective.python`. `tools/runtime/manifest.py` описывает стратегию поставки переносимого CPython 3.11.9 Windows embeddable.

## 4. Запуск

1. Положить мод (`build/libs/*.jar`) в `mods/` вместе с Fabric API и Plasmo Voice.
2. Запустить клиент (или выделенный сервер). Sidecar мод запустит сам при старте — если runtime настроен.
3. В игре: два игрока на сервере → `/detective start`.
4. Говорить с NPC: удерживать PTT Plasmo Voice (по умолчанию Left Alt) рядом с NPC, либо ПКМ по NPC → текстовый вопрос, либо `/detective talk <npc> <question>`.

Диагностика:
- Лог sidecar: `<gamedir>/detective/runtime/sidecar.log`.
- Метрики: `/detective bench`.
- Проверка конвейера: `/detective voicetest`.

## 5. Конфигурация

- `<gamedir>/detective/config/game.json` — настройки игры (создаётся при первом запуске). При некорректном содержимом файл **не перезаписывается** — правьте вручную. Перечитать в LOBBY: `/detective reload`.
- `<gamedir>/detective/config/npcs.json` — профили NPC (1–32, уникальные ID, спикеры из 9 голосов Qwen CustomVoice).

Полный список полей — [CONFIG.md](CONFIG.md).

## 6. Проверка TTS без Minecraft

```bash
python tools/tts_smoke.py "Привет, следователь" serena
```

Скрипт поднимает sidecar из `run/client/detective/runtime`, ждёт готовности (до 600 с) и синтезирует фразу в `tts_test.wav`.

## 7. Release-упаковка

```bash
python tools/package_release.py
```

Создаёт `release/detective/` и `detective-0.1.0-skeleton.tar.gz` с `manifest.json` (SHA-256 всех файлов, `models_external: true`, список требуемых моделей — сами модели не включаются).

## Быстрая диагностика проблем

| Симптом | Куда смотреть |
|---|---|
| NPC отвечают «Мне об этом ничего не известно.» | sidecar не запустился / LLM недоступна → `sidecar.log`, `/detective bench` |
| Нет субтитров на речь | фаза ≠ INVESTIGATION, игрок мёртв, Plasmo не загружен |
| Ошибка CUDA при старте sidecar | преднамеренное поведение: тихий откат на CPU запрещён, CUDA обязателен; проверьте драйверы и CUDA DLL |
| 429 busy в логе | TTS-слот занят — это нормально, мод ретраит в окне 8 с |
| Конфиг `game.json` не применяется | проверьте JSON — файл с ошибками не перезаписывается автоматически |
