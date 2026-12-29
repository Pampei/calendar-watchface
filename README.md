# Calendar Clock — циферблат с календарём для Wear OS

[![Wear OS](https://img.shields.io/badge/Wear%20OS-5%2B%20(API%2034%2B)-4285F4?logo=wearos&logoColor=white)](https://developer.android.com/training/wearables)
[![Watch Face Format](https://img.shields.io/badge/Watch%20Face%20Format-v2-0F9D58)](https://developer.android.com/training/wearables/wff)
[![Kotlin](https://img.shields.io/badge/Kotlin-JVM%2017-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Unit Tests](https://img.shields.io/badge/Unit%20Tests-56%20passing-2EA043)](#тестирование)

Классический стрелочный циферблат на **Watch Face Format (WFF)** с кольцом встреч на ближайшие 12 часов в стиле **«Сапфировый градиент»** и приложением-компаньоном для мгновенной синхронизации всех календарей телефона (включая рабочие Exchange / EAS и Google).

| На часах (Galaxy Watch 8 Classic) | Базовый рендер циферблата (`GenArt.java`, 900×900) |
| :---: | :---: |
| <img src="docs/screenshot.png" alt="Скриншот с часов Galaxy Watch 8 Classic" width="320" /> | <img src="docs/preview.png" alt="Рендер циферблата и стрелок 900x900" width="320" /> |

## Содержание

- [Возможности](#возможности)
- [Архитектура](#архитектура)
- [Синхронизация и энергопотребление](#синхронизация-и-энергопотребление)
- [Быстрый старт](#быстрый-старт)
- [Тестирование](#тестирование)
- [Генерация графики](#генерация-графики)
- [Решение проблем](#решение-проблем)
- [Технические заметки](#технические-заметки)

---

## Возможности

- **Скользящее 12-часовое окно `[now, now + 12h)`** — дуги встреч всегда соответствуют положению часовой стрелки, без наложения утренних и вечерних событий (AM/PM) и с корректной обработкой перехода через полночь и смены часового пояса / DST.
- **Кольцо в стиле «Сапфировый градиент»** (`RingRenderer`):
  - Каждая встреча плавно затухает от яркого начала к спокойному хвосту.
  - Чёткий ледяной радиальный торец в начале каждой встречи мгновенно отделяет стыкующиеся подряд события.
  - Зоны пересечения (`≥ 2` встреч) рендерятся за один проход (без накопления альфы) и выделяются тёплой янтарно-золотистой внутренней кромкой.
  - При отсутствии событий в ближайшие 12 часов возвращается `NoDataComplicationData` и кольцо очищается.
- **Синхронизация всех календарей телефона** — companion-приложение на Android читает `CalendarContract.Instances` (Google, Samsung, Exchange/EAS и локальные календари) и за доли секунды пушит снапшот на часы по Wear OS Data Layer.
- **Ближайшая встреча и дата** — подпись вида `17:30 test` (с поддержкой системного 12ч/24ч формата) и дата тем же шрифтом Baskerville, что и цифры циферблата.
- **Стрелки «Stick» и Ambient Mode** — контурные стрелки от центрального хаба, красная секундная стрелка и отдельные энергосберегающие слои для Always-On Display.

---

## Архитектура

С января 2026 года Wear OS требует декларативный **Watch Face Format** (`hasCode="false"`), в котором сам циферблат не может напрямую читать календарь. Поэтому проект разделён на четыре Gradle-модуля (три APK и общий модуль протокола):

```mermaid
flowchart LR
    subgraph Phone["Телефон (Android)"]
        CalDB[("CalendarContract<br/>(Google, EAS, Samsung)")]
        Comp["companion APK<br/>CalendarSyncWorker<br/>WearDataPusher"]
        CalDB -->|"ContentUriTrigger<br/>+ 30 мин fallback"| Comp
    end

    subgraph Watch["Часы (Wear OS)"]
        DS["datasource APK<br/>CompanionSyncListenerService<br/>CompanionStore (TTL 24ч)"]
        LocalCal[("Автономный fallback:<br/>WCS + Android Calendar")]
        Comps["Complications:<br/>Ring (SMALL_IMAGE)<br/>NextEvent (SHORT_TEXT)<br/>Date (SMALL_IMAGE)"]
        WF["watchface APK<br/>WFF XML + PNG<br/>(hasCode=false)"]

        DS --> Comps
        LocalCal -.->|"если нет свежего кэша"| Comps
        Comps --> WF
    end

    Comp -->|"Wear OS Data Layer<br/>/calendar/events (CALS)"| DS
    DS -.->|"Запрос синка<br/>/calendar/sync/request"| Comp
```

### Модули репозитория

| Модуль | Артефакт | `applicationId` | `minSdk` / `targetSdk` | Назначение |
| --- | --- | --- | --- | --- |
| `:watchface` | `watchface-debug.apk` | `ru.pampei.calendarface` | 34 / 34 | Декларативный WFF-циферблат (`res/raw/watchface.xml` + 2x PNG) |
| `:datasource` | `datasource-debug.apk` | `ru.pampei.caldatasrc` | 30 / 35 | Поставщики complications для часов, рендер кольца (`RingRenderer`) и даты (`DateRenderer`), приём данных от телефона |
| `:companion` | `companion-debug.apk` | `ru.pampei.caldatasrc` | 26 / 35 | Приложение на телефон: выбор календарей, чтение событий на 36 ч вперёд и отправка на часы |
| `:shared` | JAR-библиотека | — | JVM 17 | Общий протокол путей/capabilities (`CompanionProtocol`) и компактный бинарный кодек снапшотов (`SnapshotCodec`, magic `"CALS"`) |
| `tools/` | `GenArt.java` | — | JDK 17 | Генератор PNG-графики циферблата, стрелок и превью |
| `scripts/` | `emu-test.sh` | — | Bash / ADB | Автоматизация запуска, заливки тестовых сценариев и снятия скриншотов на Wear OS эмуляторе |

> **Важно для Wear OS Data Layer:** модули `:datasource` (часы) и `:companion` (телефон) намеренно используют **одинаковый `applicationId`** (`ru.pampei.caldatasrc`) и должны быть подписаны **одним и тем же ключом** (при локальной сборке обе сборки подписываются общим `~/.android/debug.keystore`). Иначе Google Play Services не доставит `DataItem` между устройствами.

---

## Синхронизация и энергопотребление

- **Событийная модель (без постоянного опроса):** `CalendarSyncScheduler` регистрирует `WorkManager` с `ContentUriTrigger` на `CalendarContract.CONTENT_URI`. Пока календарь на телефоне не меняется, код не выполняется и не держит wakelock.
- **Фоновая подстраховка:** периодическая задача `WorkManager` раз в 30 минут (с начальной задержкой 30 минут) страхует доставку при временной потере Bluetooth и сдвиге окна, а `BootReceiver` восстанавливает триггеры после перезагрузки телефона.
- **Автономность часов:** каждый снапшот покрывает **36 часов** вперёд и хранится атомарно в `companion_snapshot.bin` с TTL 24 часа. Если телефон недоступен дольше суток или companion не установлен, `:datasource` автоматически возвращается к чтению Wearable Calendar Service (WCS) и системного календаря часов.
- **Обновление циферблата:** после приёма снапшота `CompanionSyncListenerService` немедленно дёргает `ComplicationDataSourceUpdateRequester`; плановые обновления кольца и подписи идут раз в 5 минут, даты — раз в час плюс будильник в полночь.

---

## Быстрый старт

### Требования

- **JDK 17**
- **Android SDK** (platforms `34` и `35`, `build-tools` `35`, `platform-tools` / `adb`)
- Файл `local.properties` в корне проекта с путём к SDK:
  ```properties
  sdk.dir=/Users/<user>/Library/Android/sdk
  ```

### Сборка

```bash
./gradlew assembleDebug
```

Будут собраны три APK:

- `watchface/build/outputs/apk/debug/watchface-debug.apk` — на часы
- `datasource/build/outputs/apk/debug/datasource-debug.apk` — на часы
- `companion/build/outputs/apk/debug/companion-debug.apk` — на телефон

### Установка

1. **На часы** (включите отладку по ADB / Wi-Fi в меню «Для разработчиков»):
   ```bash
   adb -s <watch-serial> install -r watchface/build/outputs/apk/debug/watchface-debug.apk
   adb -s <watch-serial> install -r datasource/build/outputs/apk/debug/datasource-debug.apk
   ```
2. **На телефон:**
   ```bash
   adb -s <phone-serial> install -r companion/build/outputs/apk/debug/companion-debug.apk
   ```
3. Откройте на телефоне **«Календарь для часов»**, выдайте разрешение на чтение календаря, отметьте нужные календари и нажмите **«Синхронизировать сейчас»**.
4. На часах выберите циферблат **«Calendar Clock»**. Провайдеры complications привязываются автоматически через `DefaultProviderPolicy` (при необходимости их можно выбрать вручную в настройках циферблата).

> **Предупреждение для Galaxy Watch:** после `adb install -r` циферблата **не выполняйте** `adb shell am force-stop com.samsung.wear.watchface.runtime`. Пикер Samsung может зависнуть в состоянии переключения и откатиться к системным «большим часам» (лечится только перезагрузкой часов).

---

## Тестирование

### Юнит-тесты (JVM + Robolectric)

Запуск полного набора (56 тестов):

```bash
./gradlew :shared:test :datasource:testDebugUnitTest :companion:testDebugUnitTest
```

| Модуль | Тестов | Покрытие |
| --- | :---: | --- |
| `:shared` | 5 | Бинарная сериализация/десериализация `SnapshotCodec`, проверка magic/version, обрезка и edge-cases |
| `:datasource` | 36 | Скользящее 12ч окно, DST (переход на летнее/зимнее время), дедупликация и изоляция ошибок WCS, рендер «Сапфирового градиента» и янтарной кромки, `NoDataComplicationData`, кэш `CompanionStore`, обновление в полночь и 12ч/24ч формат |
| `:companion` | 15 | Чтение и фильтрация календарей (`PhoneCalendarReader`), упаковка/отправка через Data Layer (`WearDataPusher`), планировщик `WorkManager` (`CalendarSyncScheduler`) |

### Проверка на эмуляторе Wear OS

В `scripts/emu-test.sh` автоматизирована работа с AVD (по умолчанию `wear_wff`, переопределяется переменной `WEAR_AVD`):

```bash
./scripts/emu-test.sh start              # запуск эмулятора (добавьте --gui для окна)
./scripts/emu-test.sh install            # сборка, установка watchface + datasource и выдача READ_CALENDAR
./scripts/emu-test.sh seed overlaps      # сценарии: ampm | overlaps | midnight | empty
./scripts/emu-test.sh capture out.png    # пробуждение экрана, скриншот и логи CalData
./scripts/emu-test.sh stop               # остановка эмулятора
```

---

## Генерация графики

Исходники графики (циферблат, контурные стрелки, превью) генерируются скриптом `tools/GenArt.java` (Java AWT, требуется установленный в системе шрифт **Baskerville**):

```bash
javac tools/GenArt.java && java -cp tools GenArt watchface/src/main/res/drawable-nodpi
```

Базовые размеры 2x-ассетов (от логической сетки WFF `450×450`):

- `dial.png` — `900×900` (включает центральное кольцо-хаб, риски и цифры Baskerville)
- `hour_hand.png` — `28×236` (`watchface.xml`: `14×118`, `x=218`, `y=128`)
- `minute_hand.png` — `24×444` (`watchface.xml`: `12×222`, `x=219`, `y=27`)
- `second_hand.png` — `24×484` (`watchface.xml`: `12×242`, `x=219`, `y=17`)

При изменении геометрии стрелок обязательно сохраняйте соответствие `pivotY = y_pivot / height` и **чётные целочисленные** ширины, чтобы `x + width / 2 == 225` без дробей.

---

## Решение проблем

| Симптом | Причина и решение |
| --- | --- |
| Рабочие встречи (Exchange / EAS) не видны на часах | Установите `companion-debug.apk` на телефон, выдайте доступ к календарю и убедитесь, что рабочий календарь отмечен в списке. Проверьте, что `datasource` и `companion` собраны и подписаны на одной машине (один `debug.keystore`). |
| Кольцо не обновилось сразу после установки `datasource` | Подождите до 5 минут, либо нажмите «Синхронизировать сейчас» в приложении на телефоне, либо отправьте broadcast вручную: `adb shell am broadcast -a ru.pampei.caldatasrc.ACTION_REFRESH -n ru.pampei.caldatasrc/.ComplicationRefreshReceiver`. |
| Авто-привязка complications не сработала | На часах удерживайте циферблат → «Настроить» → вручную назначьте слоты «Кольцо календаря», «Ближайшее событие» и «Дата». |
| Встречи на весь день не отображаются | Ожидаемое поведение: события `allDay = 1` намеренно исключаются из часового кольца, чтобы не закрашивать все 12 часов. |
| После переустановки `watchface` отображаются дефолтные часы Samsung | Не используйте `force-stop` для `com.samsung.wear.watchface.runtime`; перезагрузите часы и заново выберите «Calendar Clock». |

---

## Технические заметки

<details>
<summary><strong>Три хранилища календаря на Galaxy Watch (почему нужен Companion APK)</strong></summary>

1. **WCS (`com.google.android.wearable.provider.calendar`)** — провайдер Wearable Calendar Service. Хранит синхронизированный Google-календарь (`instances/when/<beginMs>/<endMs>`, recurring-события уже развёрнуты, read-only, доступен без спец-подписи). Используется как первый автономный fallback, но обновляется нерегулярно и не содержит EAS-календарей.
2. **Системный `com.android.calendar` (`SamsungCalendarProviderWatch`)** — локальные события и часть синхронизации Samsung. Не разворачивает будущие события в `Instances`, поэтому `:datasource` читает таблицу `Events` напрямую как второй fallback.
3. **Хранилище «Календарь» Samsung (`WatchCalendarProvider`)** — хранит рабочие EAS/Samsung-календари на часах, но **закрыто проверкой системной подписи** и недоступно сторонним приложениям. Именно эту проблему решает `:companion` на телефоне, передавая развёрнутые инстансы напрямую по Wear OS Data Layer.

</details>

<details>
<summary><strong>Ограничения и особенности Watch Face Format (WFF)</strong></summary>

- **Кольцо и дата передаются как `SMALL_IMAGE`, а не `PHOTO_IMAGE`:** системный `WearServices` в AOSP-образах эмулятора отклоняет `PHOTO_IMAGE` (`[PackageChecker] Unexpected complication data type`). `SMALL_IMAGE` работает на всех версиях Wear OS.
- **Один тип в `SUPPORTED_TYPES` манифеста:** старый `PackageChecker` не парсит список через пробел (`"SMALL_IMAGE PHOTO_IMAGE"` воспринимается как один неизвестный тип).
- **Шрифт даты через битмап (`DateRenderer`):** рантайм WFF в `<Font family="..."/>` допускает только системные шрифты, поэтому для сохранения Baskerville дата рендерится в `SMALL_IMAGE` из `datasource/src/main/assets/baskerville.ttf`.
- **Строго целочисленные координаты в `watchface.xml`:** рантайм `DeclarativeWatchFaceRuntimePrebuilt` парсит `x`/`y`/`width`/`height` через `Integer.parseInt` и при дробном значении (например `220.5`) молча подставляет `0`, сдвигая ось вращения стрелки к краю экрана.
- **Отключение ripple при тапе:** наличие `BoundingOval` / `BoundingBox` в `ComplicationSlot` делает слот кликабельным (системный ripple и попытка `TAP_ACTION`). Отказ от bounding-элементов при явном позиционировании `PartImage`/`PartText` полностью убирает ripple.
- **Внутренние `watchFaceSlotId` в логах** нумеруются порядком следования слотов в XML, а не значением атрибута `slotId`.
- **Подсказка по Java AWT (`GenArt.java`):** вертикальное центрирование глифов выполняется формулой `y + (ascent - descent) / 2`, иначе цифры на боковых часовых позициях смещаются вверх.

</details>
