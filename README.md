# KinoLog Mobile

Мобильное Android-приложение (Kotlin + Jetpack Compose) для ведения личного каталога фильмов, сериалов, аниме и дорам, с синхронизацией через Dropbox/WebDAV/локальную папку.

## Возможности

- **Коллекция**: фильмы, сериалы, аниме, дорамы со статусами «Буду смотреть», «Смотрю», «В планах», «Брошено».
- **Поиск и фильтры** по типу и статусу.
- **Поиск метаданных**: OMDb (нужен ключ), KinoPoisk (нужен токен), Shikimori (для аниме), Plex (по вашей медиатеке, нужен URL + X-Plex-Token), ручной ввод и автоопределение по ссылке (IMDB / Кинопоиск / Shikimori).
- **Постеры и фоны** сохраняются локально (аналог `static/covers` и `static/backgrounds` в десктопной версии).
- **Прогресс** просмотра (сезон/серия), **заметки**, **личная оценка** 1–10.
- **Синхронизация**:
  - **Dropbox** (OAuth2 PKCE, без app secret в приложении)
  - **WebDAV** (Nextcloud/ownCloud и др.)
  - **Папка** (локальная/SAF)
  - Wi-Fi sync показан в UI, но пока не реализован на Android
- **Совместимость с десктопной версией**: та же схема SQLite (`titles`, `backup_log`, `dropbox_tokens`, `sync_log`, `sync_state`) и HLC-метки для разрешения конфликтов. База десктопного KinoLog может быть восстановлена на телефоне и наоборот.

## Синхронизация (Enpass-style)

Синхронизация использует пакет `kinolog_sync.zip` с `sync_info` (id хранилища, ревизия, контрольная сумма, устройство, время последнего изменения) и состояние в БД. При синхронизации сравниваются локальные/удалённые изменения и выбирается только необходимое действие:

- изменилось только локально — выгрузка в облако;
- изменилось только облако — скачивание и применение;
- изменились оба — слияние по HLC (побеждает более свежая запись) и выгрузка результата;
- изменений нет — ничего не делается.

Загрузка выполняется условно по ревизии, поэтому параллельные изменения не перезаписываются вслепую. Удаления распространяются только явными tombstone-метками (`deleted_at`), а не по отсутствию записи в облаке. Кнопки «Перезаписать облако» и «Отключить» принудительно применяют выбранное действие.

## Подключение Dropbox

1. Создайте приложение в [Dropbox Developer Console](https://www.dropbox.com/developers/apps):
   - тип: **Scoped access** (App folder или Full Dropbox) с OAuth 2
   - permissions/scopes: `files.content.write`, `files.content.read`
   - redirect URI: `http://localhost:8000/api/dropbox/callback` (или свой зарегистрированный адрес).
2. В настройках приложения скопируйте **App key**. App secret не нужен и не используется (приложение использует PKCE).
3. В KinoLog откройте **Конфиг → Дополнительно**. По умолчанию используется встроенный App key. Для смены откройте секретное меню (долгое нажатие на заголовок «Дополнительно») и укажите свой `DROPBOX_APP_KEY`. Ключ хранится локально в `config.json` на устройстве.
4. Нажмите **Подключить Dropbox** — откроется авторизация Dropbox. После входа приложение автоматически получит токены и выполнит первую синхронизацию.
   - Если встроенная страница Dropbox не отдала код (redirect URI не зарегистрирован / проблема с WebView), нажмите **Открыть в браузере**, после входа скопируйте итоговую ссылку (в ней будет `code=...`) и вставьте её в поле «Ссылка после входа (вручную)», затем нажмите «Подключить».

## Сборка

Требования: JDK 17+ (проверено на JDK 17/21), Android SDK.

```powershell
$env:JAVA_HOME="C:\Program Files\Java\jdk-21"
cd KinoLog-Mobile
.\gradlew.bat assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Автоматическая сборка (GitHub Actions)

В репозитории настроен workflow .github/workflows/android.yml:

- запускается на push/pull_request в main/master, вручную (workflow_dispatch) и при push тега *;
- собирает debug APK (./gradlew assembleDebug);
- публикует APK как artifact (kinolog-mobile-<version>-debug.apk);
- при push тега * автоматически создаёт GitHub Release и прикрепляет APK.

Скачать собранный APK можно во вкладке **Actions** → нужный запуск → **Artifacts**.

### Релиз по тегу

`ash
git tag v1.1.0
git push origin v1.1.0
`

После этого GitHub Actions соберёт APK и создаст релиз KinoLog Mobile v1.1.0 с прикреплённым APK.
## Отличия от десктопной версии

- Нет автоматического бэкапа по расписанию (APScheduler в 03:00) — синхронизация выполняется по кнопке/после подключения Dropbox.
- Нет импорта Kinorium через Playwright (в мобильной версии недоступен).
- API-ключи хранятся в `config.json` внутри приложения (экран «Конфиг»), а не в `.env`.

## Структура проекта

```text
app/src/main/java/com/kinolog/app/
  MainActivity.kt          - точка входа, навигация (Коллекция / Поиск / Конфиг)
  model/Models.kt          - модели данных и состояния синхронизации
  data/Database.kt         - SQLite (совместимо со схемой filmograf.db), sync_state/provider_state
  sync/HlcClock.kt         - гибридные логические часы (HLC)
  sync/DropboxAuth.kt      - OAuth2 Dropbox (PKCE)
  sync/DropboxSync.kt      - Enpass-style движок синхронизации
  sync/DropboxBackend.kt   - backend Dropbox
  sync/WebDavBackend.kt    - backend WebDAV / Folder (SAF/файл)
  sync/SyncBackend.kt      - интерфейс backend
  sync/ContentHash.kt      - логическая контрольная сумма таблицы titles
  api/SearchManager.kt     - OMDb / KinoPoisk / Shikimori / ссылка / ручной ввод
  images/CoverStore.kt     - локальное хранение постеров и фонов
  config/AppConfig.kt      - хранение настроек (config.json)
  ui/                      - Compose-экраны
```

## Поиск по Plex

1. Откройте https://app.plex.tv/desktop и в адресной строке/свойствах сервера найдите адрес вида http://192.168.1.10:32400 (или https://...).
2. Получите X-Plex-Token (например, из URL открытого медиа-элемента в Plex Web или через https://plex.tv/api/tokens).
3. В KinoLog: **Конфиг → Дополнительно → Plex** введите Plex URL и X-Plex-Token, нажмите «Сохранить».
4. На экране поиска выберите фильтр **Plex** и введите название — приложение выполнит поиск по вашему серверу Plex (hubs/search) и позволит добавить найденное в коллекцию.
