# Архитектура «Такт»

Kotlin Multiplatform + Compose Multiplatform. Один общий модуль `shared` содержит всю логику, дизайн-систему и 17 экранов; платформенные модули только запускают его и подключают сервисы устройства.

## Модули

| Модуль | Что внутри |
| --- | --- |
| `shared/commonMain` | Модели, календарная математика, разбор фраз, планировщик, статистика, `.ics`, хранилище, дизайн-система `TaktTheme`, навигация, экраны |
| `shared/commonTest` | Детерминированные тесты: часы `FixedAppClock`, часовой пояс Europe/Berlin, дата 18.12.2026 |
| `shared/jvmTest` | Скриншотные тесты экранов (Skia, `ImageComposeScene`) |
| `shared/{android,ios,jvm,wasmJs}Main` | `actual`-реализации: файлы/IndexedDB, речь, OCR, файлы, алерт, метрики касания |
| `androidApp` | `MainActivity`, разрешения, манифест, иконки |
| `iosApp` | Xcode-проект, Swift-мост речи (`SFSpeechRecognizer`) и OCR (`Vision`), Info.plist, PrivacyInfo, AppIcon |
| `desktopApp` | Окно Compose Desktop, меню, сочетания клавиш, упаковка MSI/EXE/DMG/PKG |
| `webApp` | Kotlin/Wasm, `index.html`, манифест и иконки установки, диагностика браузера |

## Слои `shared/commonMain`

```
app.takt
├── domain/model        TaktEvent, Decal, Attachment, EventColor, EventSymbol, UserSettings, CalendarData
├── domain/contracts    CommandInterpreter (строгая схема), SpeechRecognizer, TextRecognizer, DayPlanner,
│                       Haptics, PlatformFiles, AlertPresenter
├── domain/time         AppClock (System / Fixed), Days — неделя с понедельника
├── domain/text         Ru — даты, время 24 ч, длительности, склонения
├── data                DocumentStore/BlobStore (expect/actual), CalendarCodec (version + миграции),
│                       CalendarRepository (одна транзакция на изменение, отмена по снимку)
├── logic               Разбор фраз, конфликты и проверка, планировщик, статистика, .ics, текст со снимка, наклейки
├── platform            PlatformServices — набор сервисов устройства, который передаёт каждая платформа
└── ui
    ├── theme           TaktColors (светлая, тёмная, увеличенный контраст), TaktType, Space, Radius, TaktMetrics
    ├── art             Иконки (пути art.js → ImageVector), Тик и наклейки как векторы
    ├── components      PrimaryButton, IconButton, TaktTextField, TaktSwitch, RoundMark, EventTile, Dock,
    │                   StickyCta, AlertHost, BottomSheet, SegmentedControl, NavRow, Tag, ToastHost
    ├── nav             Route (17 экранов), Navigator (стек, возврат фокуса), NavigationBack
    └── screens         Экраны 01–17 и AppModel — состояние и действия
```

## Данные

* Хранилище — версионированный JSON-документ `{"version": N, "data": …}`. Файлы вложений и свои наклейки лежат отдельно в `BlobStore`, событие хранит только `blobId`.
* Устройства: файл `calendar.json` с атомарной заменой (`AtomicFile` на Android, `ATOMIC_MOVE` на desktop, `writeToFile:atomically:` на iOS). Браузер: IndexedDB `TaktApp`.
* Миграции читают формат прототипа (`items`, `badge`/`pos`) и переводят одну наклейку в `decals`. Встроенные data:-URL наклеек переносятся в `BlobStore`.
* `CalendarRepository.update { }` — одна транзакция: весь документ преобразуется, публикуется в `StateFlow` и записывается. Возвращает `Snapshot`, по которому `restore` отменяет изменение (удаление, план, импорт).
* Ошибка записи не теряет изменения в памяти и выдаётся одним сообщением; нечитаемое хранилище переводит приложение в режим «только в памяти» с предупреждением.

## Состояние и действия

`AppModel` держит `StateFlow` календаря из репозитория и неизменяемые состояния экранов (черновик редактора, проверка фразы, план, импорт). Экраны получают состояние и вызывают методы-действия; календарь меняет только `AppModel` через репозиторий. Интерпретатор, OCR и планировщик возвращают черновики, а не изменения.

## Карта владения файлами

Правило волн: один файл в волне принадлежит одному заданию. Контракты, тему и навигацию меняет только ведущий, между волнами.

| Путь | Владелец |
| --- | --- |
| `domain/contracts/*`, `domain/model/*`, `ui/theme/*`, `ui/nav/*`, `ui/components/*` | Ведущий (волна 0) |
| `data/*`, `domain/time/*`, `domain/text/*` | Ведущий (волна 0) |
| `logic/CommandParser.kt` + `commonTest/logic/CommandParserTest.kt` | Волна 1, задание (а) |
| `logic/Conflicts.kt`, `logic/Planner.kt`, `logic/Stats.kt` + тесты | Волна 1, задание (б) |
| `logic/Ics.kt` + `IcsTest.kt` | Волна 1, задание (в) |
| `ui/screens/AppModel.kt`, `Common.kt`, `App.kt`, `platform/PlatformServices.kt` | Волна 2, ведущий: состояние, действия, корень |
| `ui/screens/Home.kt` (01 Start, 02 Day, 03 Month) | Волна 2, группа 01–03 |
| `ui/screens/Speak.kt` (04 Add, 05 Voice, 06 Review) | Волна 2, группа 04–06 |
| `ui/screens/Editor.kt` (07 Edit, 08 Detail, 09 Files, 10 Stickers) | Волна 2, группа 07–10 |
| `ui/screens/More.kt` (11 Scan, 12 Text, 13 Plan, 14 Proposal, 15 Stats, 16 Profile, 17 Transfer) | Волна 2, группа 11–17 |
| `jvmTest/ui/ScreenshotTest.kt`, `EndToEndTest.kt` | Волна 2, приёмка экранов |
| `shared/src/androidMain/**`, `androidApp/**` (`AndroidPlatform.kt`: речь, файлы, камера, диалоги) | Волна 3, Android |
| `shared/src/iosMain/**` (`platform/Ios.kt`: мосты и `MainViewController`), `iosApp/**` (Swift, Info.plist, PrivacyInfo, AppIcon) | Волна 3, iOS |
| `shared/src/jvmMain/**` (`platform/Desktop.kt`: файлы, Tesseract), `desktopApp/**` (окно, меню, горячие клавиши, иконки) | Волна 3, desktop |
| `shared/src/wasmJsMain/**` (`platform/Web.kt`: Web Speech, файлы, Tesseract.js, история), `webApp/**` (index.html с проверкой WasmGC, манифест, иконки) | Волна 3, web |
| `.github/workflows/build.yml`, `tools/*` | Волна 3, CI и генераторы (иконка, проект Xcode) |
| `.github/workflows/*` | Ведущий |
