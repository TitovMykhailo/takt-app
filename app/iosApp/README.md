# Такт для iOS

Xcode-проект оболочки: SwiftUI показывает один `UIViewController` из Kotlin (`IosKt.MainViewController`), а Swift берёт на себя фреймворки Apple с делегатами.

| Файл | Что делает |
| --- | --- |
| `iosApp/iOSApp.swift` | Точка входа, передаёт мосты в Kotlin. Аргумент запуска `--demo` включает демо-день. |
| `iosApp/SpeechBridge.swift` | `SFSpeechRecognizer` ru-RU; на устройстве, если оно это поддерживает (`requiresOnDeviceRecognition`). Иначе экран голоса предупреждает, что звук уходит в сервис Apple. |
| `iosApp/OcrBridge.swift` | Vision `VNRecognizeTextRequest`, язык ru-RU, на устройстве. |
| `iosApp/FilesBridge.swift` | Камера или «Фото» одним системным выбором, `PHPicker` для фото и видео, `UIDocumentPicker` для `.ics`, лист «Поделиться» для экспорта, Quick Look для просмотра (видео со штатными элементами). |
| `iosApp/ModelBridge.swift` | Второй слой разбора фраз: модель Apple на устройстве (Foundation Models, iOS 26), управляемая генерация по схеме `ModelAnswer`. Фреймворк подключается слабо (`-weak_framework`), поэтому на iOS 16–18 приложение работает без него. Нужен Xcode 26. |
| `iosApp/Info.plist` | Русские тексты разрешений: микрофон, распознавание речи, камера, фото. Экран запуска — цвет `LaunchBackground` (#F7F8FA, в тёмной теме #0E131D). |
| `iosApp/PrivacyInfo.xcprivacy` | Без отслеживания и сбора данных; причины для API, которые читает Compose. |
| `iosApp/Assets.xcassets` | `AppIcon` 1024 — Тик на кобальте, непрозрачный квадрат без скруглений (`../tools/render-app-icon.cjs`). |

Диалоги подтверждения (`UIAlertController`), тактильный отклик и открытие ссылок вызываются из Kotlin (`shared/src/iosMain/kotlin/app/takt/platform/Ios.kt`).

## Сборка на Mac

Нужны Xcode 26+ и JDK 17+.

```bash
cd app
./gradlew :shared:compileKotlinIosSimulatorArm64
open iosApp/iosApp.xcodeproj
```

В Xcode выбери схему `iosApp` и симулятор, нажми Run. Фаза «Compile Kotlin Framework» сама вызывает `./gradlew :shared:embedAndSignAppleFrameworkForXcode`.

Без подписи из командной строки (так же собирает CI):

```bash
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
```

Для устройства и App Store укажи свою команду в Signing & Capabilities у обеих целей — `iosApp` и `TaktWidget` (`DEVELOPMENT_TEAM` пуст намеренно). Bundle ID задаётся в одном месте: проект → Build Settings → `APP_BUNDLE_ID` (по умолчанию `app.takt`, виджет получает `…widget` сам). С бесплатным Apple ID, если `app.takt` занят, поставь там своё, например `com.имя.takt`.

Live Activity текущего дела (iOS 16.2+): рисует расширение `TaktWidget` (`NowLiveActivity.swift`), запускает приложение (`LiveBridge.swift`); `NowAttributes.swift` входит в обе цели. В `Info.plist` — `NSSupportsLiveActivities`.

«Такт Плюс» (StoreKit 2, `StoreBridge.swift`): схема `iosApp` подключает `Takt.storekit`, поэтому в Xcode покупки можно пробовать без App Store Connect и без платного аккаунта (Debug → StoreKit → Manage Transactions). Пока в `logic/Plus.kt` `ENFORCED = false`, всё открыто бесплатно.

Виджет «Сказать дело» (`TaktWidget/`): на экране «Домой» и экране блокировки, открывает Такт сразу на голосе (`takt://voice`). Данных календаря не показывает, поэтому App Group не нужна. Виджет «Последняя встреча» (`LastMeetingWidget.swift`) показывает данные через App Group `group.<Bundle ID>` — только в сборках с `TAKT_ICLOUD=YES` (платный аккаунт); в остальных он работает как «Записать встречу». Чек-лист отправки — `../APPSTORE.md`.

`project.pbxproj` создаётся скриптом `../tools/gen-xcodeproj.py`: добавляя Swift-файл, внеси его в список скрипта и перезапусти его, либо добавь файл в Xcode.
