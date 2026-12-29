# Calendar Clock — циферблат с календарём для Galaxy Watch

Классический стрелочный циферблат + **кольцо календаря в стиле «жидкого стекла»**:
события сегодняшнего дня — секции по кругу циферблата (время события = угловое
положение, пересечения событий — более плотное стекло). Под циферблатом — подпись
ближайшего события, над центром — дата.

| На часах (Galaxy Watch 8 Classic, Wear OS 5) | Превью (900×900) |
| --- | --- |
| ![Скриншот с часов](docs/screenshot.png) | ![Превью](docs/preview.png) |

## Возможности

- **Кольцо календаря** — события дня дугами 12-часового маппинга (00:00/12:00 —
  вверху, время идёт по часовой); пересечения событий выражаются плотностью
  стекла, а не пунктиром; белая точка — начало события.
- **Стрелки «Stick»** — стержень с длинным вырезом, начинается от кольца-хаба
  в центре; красная секундная стрелка.
- **Ближайшее событие** — подпись «01:00 Test 2» под центром.
- **Дата** — тем же Baskerville, что и цифры (битмап, т.к. рантайм WFF знает
  только системные шрифты).
- Ambient mode поддерживается (алфа-варианты для всех слоёв).

## Архитектура (3 APK + общий протокол)

С января 2026 установка циферблатов на Wear OS требует **Watch Face Format (WFF)** —
декларативный XML, который рендерит платформа (`hasCode="false"`). Данные из
календаря WFF-циферблат получить сам не может, поэтому данные идут через
complications от отдельного приложения `datasource`, а для мгновенной синхронизации
всех календарей телефона (включая рабочие EAS/Exchange) используется phone companion.

```
CalendarWatchFace/
├── watchface/   WFF-циферблат (res/raw/watchface.xml + PNG), без кода
├── shared/      общий Kotlin-модуль: протокол и бинарный кодек снапшотов
├── datasource/  standalone Wear-приложение (applicationId: ru.pampei.caldatasrc):
│                ├── CompanionSyncListenerService   — приём событий по Data Layer
│                ├── CalendarRingDataSourceService  (SMALL_IMAGE) — кольцо событий
│                ├── NextEventDataSourceService     (SHORT_TEXT)  — «14:30 Встреча»
│                └── DateImageDataSourceService     (SMALL_IMAGE) — дата
├── companion/   APK для телефона (applicationId: ru.pampei.caldatasrc):
│                ├── PhoneCalendarReader            — чтение CalendarContract.Instances (36 ч)
│                ├── CalendarSyncWorker             — ContentUriTrigger + фоновая подстраховка
│                └── WearDataPusher                 — отправка на часы через DataClient
└── tools/       GenArt.java — генерация PNG (циферблат, стрелки, превью)
```

Кольцо передаётся как **SMALL_IMAGE**, а не PHOTO_IMAGE: системный
`WearServices` в старых/эмуляторных сборках отклоняет PHOTO_IMAGE
(`[PackageChecker] Unexpected complication data type`), а SMALL_IMAGE
поддерживается везде. Сервис понимает оба типа; в манифесте прописан один
тип (старый PackageChecker не разбирает список через пробел).

- Циферблат ссылается на провайдеров через `DefaultProviderPolicy
  primaryProvider="ru.pampei.caldatasrc/ru.pampei.caldatasrc.…"`,
  поэтому после установки приложения данные подхватываются автоматически.
  Если авто-привязка не сработала — вручную: циферблат → настройка
  → «Кольцо календаря» / «Ближайшее событие».

## Сборка

Требуется: JDK 17, Android SDK (platform 34 и 35, build-tools 35).
`local.properties` с `sdk.dir` (создаётся под вашу машину), gradle wrapper в комплекте.

```bash
./gradlew assembleDebug
```

Результат:

- `watchface/build/outputs/apk/debug/watchface-debug.apk` — на часы
- `datasource/build/outputs/apk/debug/datasource-debug.apk` — на часы
- `companion/build/outputs/apk/debug/companion-debug.apk` — на телефон (одинаковые `applicationId` и ключ подписи с `datasource`, что требуется для Wear OS Data Layer)

## Установка на часы и телефон

1. Включить USB-отладку на часах (Настройки → Для разработчиков) и подключить
   к Mac, либо скопировать оба APK на часы и открыть файл-менеджером.
2. Установить два APK на часы:
   ```bash
   adb -s <serial-часов> install watchface/build/outputs/apk/debug/watchface-debug.apk
   adb -s <serial-часов> install datasource/build/outputs/apk/debug/datasource-debug.apk
   ```
3. Установить companion-APK на телефон (по ADB или скопировав файл на телефон):
   ```bash
   adb -s <serial-телефона> install companion/build/outputs/apk/debug/companion-debug.apk
   ```
4. На телефоне открыть **«Календарь для часов»**, выдать доступ к календарю, при
   необходимости выбрать нужные календари и нажать «Синхронизировать сейчас».
5. На часах выбрать циферблат **«Calendar Clock»** в пикере циферблатов (если
   companion не установлен, `datasource` продолжит автономно читать WCS и
   системный календарь часов).

> После `adb install -r` watchface-APK рекомендуется НЕ force-stop'ить
> `com.samsung.wear.watchface.runtime`: при неудачном совпадении модуль пикера
> Samsung может застрять в состоянии «уже переключаю» и перестать поднимать
> рантайм (симптом — дефолтный «большой часы» вместо лица). Лечение —
> перезагрузка часов.

## Источники данных (как это устроено на Galaxy Watch)

На часах **три разных хранилища** календаря:

1. **WCS — `com.google.android.wearable.provider.calendar`** (провайдер приложения
   `com.google.android.wearable.app`, «Wearable Calendar Service»). Туда синкается
   Google-аккаунт, его читает Google Календарь на часах. **Главный источник** для
   `loadToday`. URI: `instances/when/<beginMs>/<endMs>` (колонки: `title, begin,
   end, eventColor, allDay, calendar_id`, инстансы уже развёрнуты — recurring
   работает). Провайдер read-only, без проверки разрешений/подписи — читаем
   напрямую.
2. **Системный `com.android.calendar`** (Samsung-priv-app
   `SamsungCalendarProviderWatch`). Наполняется каналом телефон→часы
   (mobileservice) и локальными вставками. Второй источник; Samsung-провайдер
   **не разворачивает будущие события** в `Instances`-виде, поэтому читаем таблицу
   `Events` напрямую и фильтруем по дню.
3. **Хранилище приложения «Календарь» Samsung** (`com.samsung.android.calendar.watch`,
   `WatchCalendarProvider`). Там живут EAS/Samsung-календари, прилетевшие с
   телефона. **Закрыто проверкой подписи** (только `com.samsung.android.wearable.sysui`,
   `com.android.providers.calendar` и Samsung-подписанные циферблаты) — стороннему
   приложению недоступно. Поэтому рабочие (EAS) события нужно продублировать в
   Google-календарь, чтобы они пришли в WCS.

События из обоих читаемых источников мержатся, дедупликация по паре (start, end).
Кольцо в стиле «жидкого стекла» (`RingRenderer.drawGlassSegment`, три прохода):
широкое мягкое свечение, полупрозрачное тело с радиальным градиентом
(прозрачный светлый внутренний край → глубокий внешний) и тонкая светлая
кромка по внешнему радиусу. Пересечения событий выражаются не пунктиром, а
плотностью: обычные события полупрозрачнее (alpha ×0.55), на пересечениях —
полная плотность. Точка в начале события — белая. `eventColor` (или
fallback-палитра по `calendar_id`) сохраняется в модели и пишется в лог, но в
рендере не используется.

Дата — это не системный DAY_AND_DATE, а изображение из
`DateImageDataSourceService` (SMALL_IMAGE, `DateRenderer`): рантайм WFF
разрешает в `Font family` только имена системных шрифтов
(`Typeface.create(name)`), на часах Baskerville нет, поэтому дата рендерится
битмапом тем же Baskerville, что и цифры циферблата (TTF лежит в
`datasource/src/main/assets/baskerville.ttf`).

## Ограничения

- Период обновления: кольцо и подпись события — раз в 5 мин, дата — раз в час
  (ограничение системных complications).
- Узкое место свежести — Google-синка на часах (обычно ~раз в сутки).
- Вседневные события (без времени) на кольце не показываются.
- Если событие длиннее 12 часов, дуга обрезается границами скользящего 12-часового окна.
- При отсутствии событий в ближайшие 12 часов сервис возвращает `NoDataComplicationData`, и кольцо очищается (проверено на Wear OS эмуляторе `wear_wff`).

## Генерация artwork

PNG (циферблат, стрелки, превью) генерирует `tools/GenArt.java` (Java AWT,
нужен системный шрифт Baskerville):

```bash
javac tools/GenArt.java && java -cp tools GenArt watchface/src/main/res/drawable-nodpi
```

При изменении дизайна стрелок нужно сохранить скалярную геометрию: pivot стрелок
в `watchface.xml` должен совпадать с точкой поворота в PNG (`pivotY = y_pivot / height`).

Размеры PNG (2x от design 450×450): dial 900×900, hour_hand 28×236
(бокс 14×118, x=218 y=128), minute_hand 24×444 (бокс 12×222, x=219 y=27),
second_hand 24×484 (бокс 12×242, x=219 y=17). Кольцо-хаб в центре — часть dial.png
(белый ring, stroke 10, r=19 в 900px).

Цифры циферблата — обычный Baskerville (font 88 в 900px-пространстве, `#E8EAED`),
рисуются напрямую `drawString`. Часовые риски — короткие палочки
(r 443→390, stroke 8 в 900px), минутные — 444→428, stroke 5.

Подсказка по AWT: вертикальное центрирование глифа — `y + (ascent - descent)/2`
(не `y - ...`), иначе цифры уезжают вверх с growing-эффектом на боковых
часовых позициях.

## Особенности, найденные при отладке на эмуляторе

- **PHOTO_IMAGE отклоняется** старым системным `WearServices` (AOSP-образ
  эмулятора): `[PackageChecker] Unexpected complication data type
  PHOTO_IMAGE` → провайдер не назначается (`provider=null`). Поэтому кольцо
  идёт как `SMALL_IMAGE` (см. выше). На актуальных Wear OS 5 PHOTO_IMAGE
  поддерживается — сервис понимает оба типа.
- **`SUPPORTED_TYPES` в манифесте — один тип.** Тот же PackageChecker не
  разбирает список через пробел: `"SMALL_IMAGE PHOTO_IMAGE"` воспринимается
  как одно неизвестное имя и отклоняется целиком.
- Внутренние id слотов в логах (`watchFaceSlotId=11/12/13`) нумеруются
  **порядком появления слотов в документе**, а не атрибутом `slotId`.
- **Целочисленные атрибуты в `watchface.xml` обязаны быть целыми.**
  Рантайм (DeclarativeWatchFaceRuntimePrebuilt, декомпиляция: `x3.a.c()`)
  парсит `x`/`y`/`width`/`height` через `Integer.parseInt`, и при
  `NumberFormatException` **тихо возвращает дефолт 0**. `x="220.5"` → `x=0`:
  точка поворота стрелки смещается с центра на левый край экрана — минутная
  (x=220.5) «исчезала», секундная (x=223.5) рисовалась хордой, смещённой
  ~70px от центра при верном угле. Правило: только целые, ширины — чётные,
  чтобы `x + width/2 == 225` точно.
- **`BoundingOval`/`BoundingBox` в `ComplicationSlot` = его tap-цель.**
  Слот с bounding-формой кликабелен: тап по нему рисует системную
  ripple-анимацию (круг от точки нажатия) и вызывает tap-действие
  (`DWF:Launch ... there is no intent to launch`), даже без `<Launch>` в XML
  — рантайм по умолчанию регистрирует на каждый слот «complication tap»
  (ждёт `TAP_ACTION` в данных провайдера). Чтобы слот НЕ был кликабелен —
  не декларировать `BoundingOval`/`BoundingBox` (позиционирование картинки/
  текста задаётся явно через внутренний `PartImage`/`PartText`, рендер от
  этого не меняется). Проверено на Galaxy Watch 8 (Wear OS 5): без
  bounding ripple исчезает полностью.
