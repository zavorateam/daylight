# DAYLIGHT CLOCK — канон проектирования

**Версия:** 1.3.0  
**Статус:** `CANDIDATE — OWNER REVIEW REQUIRED`  
**Мокап:** `mockup/DaylightClock.html` — один автономный HTML-файл  
**Нативная цель:** Android · Kotlin · Jetpack Compose · Material 3 Expressive  
**Язык интерфейса:** русский, с локализуемой моделью строк.

## 1. Приоритет требований

1. Явные решения владельца проекта и исходная математическая модель Daylight Wake-up 0.3.1.
2. `references/alarm_cards_reference.webp` — источник истины для внешнего вида карточек будильников.
3. Этот канон и связанные файлы `DESIGN_TOKENS.json`, `COMPONENT_CATALOG.md`, `ADAPTIVE_LAYOUTS.md`, `DOWNMENU_SPEC.md`.
4. Однофайловый интерактивный мокап — источник конкретных состояний, композиции и поведения, но не исходный код для механического переноса в Compose.
5. Платформенные рекомендации Android — применяются без подмены утверждённой визуальной системы типовыми шаблонами.

При противоречии визуального референса, документа и платформенного ограничения требуется зафиксировать конфликт и сохранить исходный дизайн до отдельного решения. Нельзя молча заменять его стандартной библиотечной карточкой.

## 2. Продукт

Daylight Clock — самостоятельное local-first приложение часов. Основные функции: мировое время, интерактивный глобус, будильники, несколько таймеров, секундомер, Daylight Wake-up, история сна, уведомления, настройки и пять семейств виджетов. Это не системная оболочка, не модификация APK часов Android и не клон Google Clock.

Приложение не должно создавать впечатление, что mock data — реальные источники. До подключения runtime-интеграций все записи, погодные данные, истории, уведомления, синхронизации и виджеты имеют демонстрационный статус.

## 3. Арт-дирекшн

Визуальная выразительность строится на временной типографике, вертикальных пропорциях карточек, нескольких крупных цветовых плоскостях, ограниченной геометрии и чётком контрасте состояний. Не использовать абстрактное чередование форм ради «выразительности».

### 3.1 Общий chrome

- Глобальная текстовая шапка отсутствует.
- В правой верхней части — ровно две круглые иконные кнопки: уведомления и настройки. В мокапе видимый диаметр 42 px на compact и 44 px на wide; на Android видимый control может быть меньше минимальной интерактивной области, но hit target не меньше 48 dp.
- Нет глобального названия приложения вверху, названий экранов, kicker/overline и описательных подзаголовков.
- Содержание экрана начинается непосредственно с основного функционального объекта.
- Текст остаётся для значений, коротких меток, доступности, форм и необходимых объяснений статуса. Не использовать маркетинговый текст, поясняющие абзацы и повторять информацию, уже видимую из состояния.
- Главная навигация остаётся отдельным компонентом: bottom navigation на compact, rail или supporting navigation pane на больших окнах. Она не является шапкой и не заменяет DownMenu.

### 3.2 Будильники — обязательный визуальный эталон

Референс показывает компактную плотную сетку из двух вертикальных карточек в строке. Карточка — самостоятельная цветовая плоскость, не обычная стандартная M3 surface с небольшим временем внутри.

- Активная карточка — насыщенный коралловый фон и очень тёмные временные цифры.
- Неактивная карточка — глубокая сливовая/фиолетовая поверхность и приглушённые светлые цифры.
- Время занимает основную площадь. Цифры высокие, узкие, тонкие, с характерным рисунком дисплейного condensed face.
- AM/PM — небольшая вторичная метка в нижней правой зоне времени.
- Toggle интегрирован в нижнюю часть карточки. Активное/неактивное состояние различается и цветом, и положением thumb, и checked-state.
- Трёхточечное меню действий расположено в верхнем правом углу карточки. Оно не должно перекрываться временными цифрами или становиться некликабельным.
- Название и дни повтора могут присутствовать в accessibility label и редакторе, но не должны перегружать основную композицию карточки.
- Две колонки на compact, пока полезная ширина каждой карточки не падает ниже примерно 138 dp; ниже — одна колонка.
- Карточки вытянутые вертикально; целевое соотношение и размер зависят от доступной ширины. Не превращать их в квадратные тайлы.

В мокапе 390 px: карточка около 178.5 × 273 px. В 320 px: около 143 px шириной; высота зависит от текущих constraints. Это измерения CSS viewport, не фиксированные Android dp.

### 3.3 Типографика времени

В текущем однофайловом HTML-мокапе встроен через data URI шрифт **Noto Sans Display Condensed ExtraLight**, файл семейства Noto Sans Display, лицензия SIL Open Font License 1.1. Он используется именно как временной дисплей, а не как общий body-font.

- Требуемый визуальный силуэт: узкий, высокий, очень лёгкий, табличные цифры.
- В мокапе `@font-face` объявляет вес 200; используется `font-variant-numeric: lining-nums tabular-nums`; умеренная горизонтальная optical adjustment `scaleX(.78)` используется только для временного рисунка и не должна заменять подходящий шрифт.
- Старые значения `scaleX(.50/.51)` и системный fallback как основное решение запрещены: они искажали ширину и ломали геометрию строки.
- Не использовать Roboto/Inter Medium/Bold как замену временной типографике.
- В нативном приложении добавить тот же лицензированный font asset в проектные ресурсы и применить отдельный `TimeDisplay` composable. Не полагаться на наличие системного шрифта или CSS fallback. После интеграции сверить форму цифр на скриншотах Android; не заявлять визуальную эквивалентность до такой проверки.
- Body, labels и настройки могут использовать поддерживаемую системную M3 typography scale; временной дисплей — отдельный брендовый стиль.
- Визуальное время и accessibility-строка разделены: TalkBack получает локализованное полное время, не чтение декоративных span по частям.

### 3.4 Геометрия

- Крупные скруглённые прямоугольники — функциональные карточки и контейнеры данных.
- Круги — иконные action controls, аналоговые циферблаты, маркеры и переключатели, то есть элементы с круговой семантикой.
- Пилюли — сегментированные переключатели режимов и короткие фильтры.
- Нельзя свободно смешивать квадраты, круги и радиусы как декор.
- Единый регулируемый радиус приложения — `screenCornerRadius`, диапазон 0–48 dp, начальное значение 28 dp. `DownMenuRadius == screenCornerRadius`. Радиусы карточек и controls выводятся из token roles, а не управляются независимыми несогласованными sliders.

## 4. Цветовая система

Все компоненты используют семантические роли из единого token source: `background`, `surface`, `surface2`, `surface3`, `text`, `muted`, `border`, `accent`, `accentText`, `secondary`, `teal`, `warning`, `danger`, `shadow`.

Обязательные палитры:

1. **Midnight Plum** — базовая: почти чёрный сливовый фон, фиолетовые поверхности, коралловое активное состояние, лавандовый вторичный акцент.
2. **Sunrise** — тёплая светлая.
3. **Graphite** — нейтральная тёмная.
4. **Ocean** — глубокая синяя/бирюзовая.
5. **Lavender** — светлая лавандовая.
6. **AMOLED Black** — чёрная основа с контролируемыми контрастными surface layers.

Режимы: light, dark, system, scheduled/automatic. Dynamic Color и пользовательский accent — опции платформенного runtime, а не хаотические локальные HEX. Один статус не может кодироваться только цветом: сохраняются форма, положение переключателя, метка или семантическое состояние.

## 5. Независимые контейнеры и компонентная декомпозиция

Каждый видимый функциональный элемент имеет собственную ответственность, ограниченную layout-область и отдельный компонент. На mockup это обозначается `data-component`; в Compose — отдельный `@Composable` или небольшой переиспользуемый компонент с явно определёнными параметрами. Нельзя строить экран одним монолитным composable/HTML-блоком, внутри которого вся логика, разметка и состояние неразделимы.

Основная декомпозиция:

- App shell: `ScreenHost`, `FloatingGlobalActions`, `BottomNavigation`, `NavigationRail`, `DownMenuHost`.
- Будильники: `AlarmGrid`, `AlarmCard`, `AlarmTimeDisplay`, `AlarmPeriod`, `AlarmCardMenu`, `AlarmSwitch`, `AlarmEditor`, `AlarmRinging`.
- Мировое время: `ClockModeControl`, `GlobeViewport`, `GlobeRenderer`, `RendererStatus`, `GlobeTimeScrubber`, `CityStrip`, `CityList`, `CityRow`, `CityDetailSheet`.
- Часы: `TimeDisplay`, `AnalogClockFace`, `ClockHands`, `HybridClock`.
- Таймеры: `TimerGrid`, `TimerCard`, `TimerTimeDisplay`, `TimerProgress`, `TimerControls`, `TimerEditor`, `TimerCompletion`.
- Секундомер: `StopwatchReadout`, `StopwatchControls`, `LapList`, `LapRow`, `LapMetrics`.
- Wake/Sleep: `WakeFocusCard`, `WakeWindow`, `WakeInputStatus`, `SleepMetricCard`, `SleepChart`, `SleepSessionRow`.
- Настройки: `SettingsSectionList`, `SettingsDetail`, `SettingRow`, `SwitchControl`, `SegmentedControl`, `ThemePalettePicker`, `ShapeControl`.
- Widgets: `WidgetGallery`, `WidgetInstance`, `WidgetPreview`, `WidgetConfigurator`.
- Notifications: `NotificationFilters`, `NotificationItem`, `NotificationActions`.

Правила композиции:

1. Компонент получает только нужные данные и callbacks; бизнес-правила не прячутся в UI.
2. Состояние поднимается к экранному state holder/ViewModel; формы имеют typed draft state и внятные события.
3. Вложенная навигация не уничтожает незавершённый родительский draft.
4. Независимая карточка или control не зависит от DOM-порядка другого компонента для своей логики.
5. Вложенные контейнеры ограничивают размеры через `minWidth=0`, `weight`, `BoxWithConstraints` и maxWidth/height; декоративный контент обрезается в своём viewport.
6. Интерактивные controls имеют семантику, состояние disabled/selected/checked и доступный label.

## 6. Навигация и экраны

Главные destinations: World Clock, Alarms, Timers, Stopwatch. Daylight Wake-up и Sleep History могут входить в быстрые действия или быть доступны из релевантных карточек и настроек. Дополнительные destinations: Settings, Widgets, Notifications, state gallery (только QA/mockup).

### 6.1 World Clock

Три режима: `globe`, `list`, `combined`. Глобус не должен быть просто статичным фоном за перечнем городов.

- Сферический renderer с drag rotation, pinch/scroll zoom, selected city, hit targets, городскими маркерами, timestamp-driven day/night shading, изменяемым UTC временем.
- В режиме `combined` на compact — глобус сверху, горизонтальная city strip снизу. На expanded и выше — globe и list/detail рядом, если размер сцены сохраняет комфортный диаметр.
- Контейнер глобуса имеет явные width/height constraints. Размер сферы равен `min(maxSphereSize, availableWidth, availableHeight)` с сохранением 1:1 и clipping внутри viewport. Ни canvas, ни overlay, ни marker не выходят за пределы контейнера/окна.
- Терминатор вычисляется по времени и солнечному вектору, не статическая половина глобуса.
- City detail: city/country, IANA `ZoneId`, локальные время и дата, динамический UTC offset, отличие от home zone, favourite и set-as-home.
- Часовые пояса на географии нельзя изображать без актуальных и лицензированных polygon data. Иллюстративные линии не называют границами поясов.
- Режим renderer отображается честно: `3D`/`WebGL` только когда реально выбран и работает соответствующий путь; `2D` — когда используется fallback. В текущем браузерном окружении проверен 2D fallback с GSHHG-derived береговой геометрией; full 3D runtime нативной версии не подтверждён.

### 6.2 Alarm

Поддержка списка, создания/редактирования, enable/disable, повторения по дням, звука, громкости, fade-in, вибрации, Snooze, auto-stop, smart/Daylight Wake flag, contextual menu и demo ringing state. При редактировании текущая enabled state не должна самопроизвольно меняться. Сохранение должно удерживать все выбранные значения после выхода из вложенных selectors.

### 6.3 Timers

Несколько независимых таймеров с названием, длительностью, remaining, running/paused/finished state, progress, start/pause/reset/stop, presets, editor, completion action (dismiss/repeat) и demo history. В native runtime рассчитывать состояние от абсолютного deadline/instant и корректно восстанавливаться после процесса; не считать прошедшее время количеством UI ticks.

### 6.4 Stopwatch

Большой readout, Start/Pause/Reset/Lap/Save, lap history, interval/delta и best/worst. Для измерения elapsed time в runtime используется monotonic clock; системное wall-clock время не заменяет duration clock.

### 6.5 Daylight Wake-up

Показывает wake time/window, состояние данных и статус персонализации. В мокапе `08:00` и окно `07:30–08:30` — синтетические placeholders; HTML не вызывает Python model и не делает предсказание.

### 6.6 Sleep History

Синтетическая история только с явной меткой `Demo`. Не выдавать искусственные значения за PSG, реальные стадии сна, медицинские данные или результат wearable.

### 6.7 Settings

Разделы: Appearance, Navigation, Connectivity, General Clock, Alarms, Timers/Stopwatch, Locations, Calendar, Home Assistant, Widgets, Privacy/Data, About/Licenses. Контролы прототипа обязаны менять локальное state или открывать именованный flow. Нельзя оставлять видимые inert controls.

### 6.8 Widgets

Пять семейств: World Clock, Alarm, Timer, Stopwatch, Daylight Wake-up. Для каждого: small/medium/large; per-instance configuration; Digital/Analog/Hybrid where meaningful; theme/accent/opacity; selected fields and allowed quick actions. Изменение одного экземпляра не меняет другие. HTML показывает только previews, это не реально размещённые Android launcher widgets.

### 6.9 Notifications

Категории: alarms, Daylight Wake-up, weather, calendar, Home Assistant, sync, permissions, system warnings. Read/unread, filter, clear, deep link. Demo notice явно не изображает подтверждённую системную доставку будильника.

## 7. Digital / Analog / Hybrid

Глобальный clock style и локальные overrides доступны для раздела, city и widget. Digital: крупные цифры, 12/24h, AM/PM, дата, секунды. Analog: face, hour/minute и необязательная second hand, classic/minimal dial, smooth/stepped motion. Hybrid: аналоговый циферблат + читаемое digital время. В Analog-only нельзя показывать повторяющееся цифровое время как главный дубль. Reduce Motion отключает плавную анимацию секунд/переходов по запросу пользователя или системы.

## 8. DownMenu — общий контракт

Один bottom-anchored host для всех локальных selector, contextual actions, edit sheets, city details, theme/style pickers, sound/repeat/Snooze/auto-stop и widget configurators.

- Backdrop dim, drag handle, spring entry, small/medium/expanded detents, drag/swipe up/down, outside tap, explicit close.
- Nested sheet navigation stack; Android Back/Escape закрывает только текущий уровень, затем родителя.
- Родительские form drafts сохраняются при открытии nested choice и после возврата; проверять sound, Snooze, auto-stop, repeat, timezone, widget style/size.
- Длинный контент скроллится внутри sheet; IME меняет доступную высоту, не скрывая активное поле/действия.
- Edge-to-edge insets, focus transfer в sheet и возврат фокуса на opener после закрытия, TalkBack/keyboard/D-pad traversal без ловушки фокуса.
- На широком окне ширина ограничена и центрируется по горизонтали, sheet остаётся выровнен по нижнему краю.
- `DownMenuRadius` читает `screenCornerRadius`, отдельный независимый token запрещён.

Подробный interaction contract — `DOWNMENU_SPEC.md`.

## 9. Адаптивность

Layout определяется шириной и высотой текущего application window, fold posture и occlusion, а не именем устройства. Целевые width classes:

| Класс | Ширина окна | Канонический layout |
|---|---:|---|
| Compact | <600 dp | одна основная колонка; bottom nav; две колонки alarm cards, если tile ≥138 dp |
| Medium | 600–839 dp | rail или bottom nav; 2-column cards; supporting pane только при достаточной ширине |
| Expanded | 840–1199 dp | list-detail; globe + city list side-by-side; multi-column tools |
| Large | 1200–1599 dp | persistent rail/pane; bounded content; поддерживающие панели |
| Extra Large | ≥1600 dp | multi-pane, max content widths, никаких растянутых phone cards |

Высотный класс рассматривается отдельно. В landscape и split-screen уменьшаются hero-объекты, глобус, вертикальные отступы и временные карточки. На foldables сохраняются выбранный route, draft forms, scroll и selected entities при изменении posture. Ни один критический control не располагается под hinge/occlusion.

См. `ADAPTIVE_LAYOUTS.md`.

## 10. Доступность и motion

- Нативная интерактивная область не меньше 48×48 dp; визуальная иконка может быть меньше.
- TalkBack labels и state descriptions для времени, switches, globe modes, timer controls и sheet actions.
- Keyboard/D-pad navigation, focus indication, focus restoration, не захватывать Back/IME вне активного sheet.
- Контраст проверяется на всех шести палитрах; статус не только цветовой.
- Учитывать font/display scaling без обрезания цифр/labels. При доступности сохранять time glyphs выразительными, но не жертвовать читабельностью и touch targets.
- Reduce Motion отключает непрерывное декоративное движение, крупные перемещения и overshoot. Gesture-only action всегда имеет альтернативный control.

## 11. Данные, приватность и границы mockup

- Мокап работает локально. Нет реальных запросов, OAuth, Calendar Provider, HA, погодных API, системных разрешений, AlarmManager delivery или launcher AppWidget.
- Demo data не должны выглядеть как факт подключения; все synthetic sleep, weather, notification and widget sample states маркируются.
- App Connectivity controls управляют только будущими сетевыми источниками самого приложения и не переключают системный Wi-Fi/mobile radio.
- Calendar/location/HA/weather — только opt-in runtime integrations с явными permissions/consent и secure storage. Запрещено хранить credentials в исходнике или логах.
- Экспорт/импорт/удаление локальных записей и permission/privacy controls описываются как продуктовый контракт, не имитируются как выполненные системные действия.
- Виджеты не обещают refresh каждую секунду; сохраняют absolute target/completion instant, учитывают лимиты ОС, показывают потенциально stale state.

## 12. Математический контракт Daylight Wake-up 0.3.1

Оригинальные файлы в `model-reference/daylight_wakeup_model/` и архив `daylight_wakeup_model_0.3.1.zip` остаются неизменяемым Python reference.

- `daylight_wakeup_model.py`: перенос света через sky/окно/стекло/горизонт/комнату/положение кровати и глаз; моделирует photopic eye illuminance profile. Сам по себе не преобразует photopic lux в melanopic EDI.
- `wake_optimizer.py`: неопределённость момента засыпания; точный exponential Process S; optional Process C из пяти гармоник только при валидном biological phase anchor; variable-duration lognormal NREM–REM renewal; optional PSG stage probabilities/N3 penalty; sleep adequacy; measured melanopic EDI coverage (threshold 80% по manifest); ranking кандидатов, quantiles, status и missing inputs.
- Статусы передаются без переименования: `provisional_not_personalized`, `partially_personalized`, `high_personalization_requires_external_validation`. Последний не означает clinical validation и не является brain-readiness probability.
- Нет phase anchor — Process C disabled. Запрещены выводы circadian phase из local clock time/sunrise без anchor; запрещены фиксированные 90-minute cycles; wearable stages не являются PSG; closed-eye и open-eye profiles различаются.
- `score_q05/q95` не трактуются как полная неопределённость модели.
- До Kotlin port создавать типизированные JSON fixtures из Python с фиксированным seed, описанными tolerances и parity suite. Не менять формулы по интуиции.
- Мокап не выполняет Python и не отображает результат расчёта. В нём только placeholder и статусы отсутствующих входных данных.

Полное объяснение — `docs/MATHEMATICAL_MODEL.md`; исходный код не переформатировать и не «улучшать» в UI-задаче.

## 13. Нативная архитектура

- Kotlin domain types, immutable UiState, typed UI events и reducer/use cases.
- Отдельные ViewModel/state holder и repository границы; Compose не вычисляет доменные правила внутри composable.
- `StateFlow`/coroutines для async state, lifecycle-aware collection, устойчивые IDs, локальное хранение через Room/DataStore по назначению.
- Timezone operations через IANA `ZoneId`, учёт DST и изменения offset.
- Alarm scheduling использует Android-supported alarms/notifications и необходимые разрешения; не использовать hidden APIs/root/ADB shell/device hacks.
- Timer deadlines — абсолютный instant; stopwatch duration — monotonic source.
- Renderer отделён интерфейсом от экрана; 2D fallback и full 3D должны быть явно различимы.
- Компоненты и screen layouts должны быть пригодны для unit/UI/navigation/state tests.

## 14. Критерии визуального качества

Перед принятием проверять реальные скриншоты, не только compilation/DOM. Обязательные области: 320/360/390/430 compact, medium/foldable open/closed, expanded tablet, large/XL, landscape, split-screen; all palettes/light-dark; alarms active/inactive/editor; globe modes/day-night; DownMenu detents/nested/IME/Back; timer, stopwatch; wake no-data state; widgets. Для каждого screenshot смотреть clipping, font face/weight, spacing, viewport containment, text density, touch target and contrast.

В текущей браузерной проверке проверены 6 viewport sizes × 10 routes, no horizontal overflow, globe containment and key interactions. Это не заменяет Android device QA, TalkBack/IME validation, foldable testing или проверку полного 3D renderer. См. `docs/VALIDATION_REPORT.md`.

**Статус принятия:** канон и новый mockup — candidate. Финальное visual approval остаётся за владельцем проекта.
