# Такт на iPhone через TestFlight

Поставить тестовую сборку на свой iPhone без Mac можно только через TestFlight. Собирает и выгружает её задача `testflight` в `.github/workflows/build.yml` на macOS-раннере GitHub. Подписывает сама Xcode по ключу App Store Connect API, поэтому сертификаты и профили вручную делать не нужно.

## Один раз: подготовка у Apple

1. **Apple Developer Program** (99 $ в год): https://developer.apple.com/programs/. Без него TestFlight недоступен.
2. **Team ID**: developer.apple.com → Account → Membership details → Team ID (10 символов).
3. **Bundle ID**: Certificates, Identifiers & Profiles → Identifiers → «+» → App IDs → App. Explicit Bundle ID, например `app.takt` (если занят — свой, например `com.твоёимя.takt`).
4. **Запись приложения**: App Store Connect → Приложения → «+» → Новое приложение. Платформа iOS, имя «Такт» (если занято — «Такт — календарь»), основной язык — русский, Bundle ID из шага 3, SKU — любой, например `takt`.
5. **Ключ API**: App Store Connect → Пользователи и доступ → Интеграции → App Store Connect API → «+». Роль **Admin** (нужна, чтобы Xcode мог сам создать сертификат и профиль). Скачай файл `AuthKey_XXXXXXXXXX.p8` — его дают скачать один раз. Запиши Key ID и Issuer ID с той же страницы.
6. **iCloud** (календарь на всех устройствах): Identifiers → «+» → **iCloud Containers** → `iCloud.` + Bundle ID из шага 3 (например `iCloud.app.takt`). Потом открой App ID из шага 3 → включи **iCloud** → CloudKit/Documents → отметь этот контейнер → Save. Сборка TestFlight включает iCloud сама (`TAKT_ICLOUD=YES`). Чтобы включить его в сборке из Xcode: Build Settings → User-Defined → `TAKT_ICLOUD` = `YES` (только с платным аккаунтом; с бесплатным Apple ID оставь `NO`, иначе Xcode не подпишет приложение).
7. **App Group** (виджет «Последняя встреча»): Identifiers → «+» → **App Groups** → `group.` + Bundle ID (например `group.app.takt`). Потом в App ID приложения и в App ID виджета (`… .widget`) включи **App Groups** и отметь эту группу → Save. Включается тем же `TAKT_ICLOUD=YES`; без него виджет — просто кнопка «Записать встречу».

## Один раз: секреты в GitHub

Репозиторий → Settings → Secrets and variables → Actions:

| Тип | Имя | Значение |
| --- | --- | --- |
| Secret | `APPLE_TEAM_ID` | Team ID из шага 2 |
| Secret | `ASC_KEY_ID` | Key ID ключа |
| Secret | `ASC_ISSUER_ID` | Issuer ID |
| Secret | `ASC_KEY_P8` | всё содержимое файла `.p8`, вместе со строками `-----BEGIN PRIVATE KEY-----` и `-----END PRIVATE KEY-----` |
| Variable (вкладка Variables) | `IOS_BUNDLE_ID` | только если Bundle ID не `app.takt` |

Ключ не попадает в репозиторий и в логи: задача кладёт его во временную папку раннера и удаляет в конце.

## Каждая сборка

1. GitHub → Actions → Build → Run workflow, ветка `claude/magical-albattani-q9zusd`. Отметь «Выгрузить iOS-сборку в TestFlight»; Windows и macOS можно снять.
2. Задача идёт 20–40 минут. Потом Apple обрабатывает сборку ещё 5–30 минут, письмо придёт на почту аккаунта.
3. App Store Connect → приложение → TestFlight → Внутреннее тестирование → «+» группа → добавь себя (свой Apple ID должен быть в «Пользователи и доступ»). Для внутренних тестировщиков проверка Apple не нужна.
4. На iPhone поставь приложение **TestFlight** из App Store, прими приглашение из письма и нажми «Установить».

Номер сборки берётся из номера запуска workflow, поэтому каждая новая выгрузка принимается без ручных правок. Сборка в TestFlight живёт 90 дней.

## Если задача упала

- «Нет секрета …» — не заполнен секрет из таблицы выше.
- `No profiles for 'app.takt' were found` или ошибка доступа — у ключа роль не Admin, либо Bundle ID в App Store Connect не совпадает с `IOS_BUNDLE_ID`.
- `No suitable application records were found` — нет записи приложения (шаг 4) с этим Bundle ID.
- Ошибки компиляции Kotlin или Swift — сначала должна пройти задача `macos` (сборка для симулятора).
