# Компонентный каталог — Daylight Clock 1.2

**Правило:** каждый элемент ниже — самостоятельный bounded container/Composable. Компонент принимает данные и callbacks, не владеет доменной логикой. В HTML те же границы помечаются `data-component`.

| Компонент | Данные/параметры | Состояния и события | Контейнер/роль |
|---|---|---|---|
| `ScreenHost` | route, insets, window class | route/resize/focus | единственная viewport-область контента |
| `FloatingGlobalActions` | unread state, action callbacks | notifications/settings | ровно две круглые иконные кнопки; без текстовой шапки |
| `GlobalActionButton` | icon, contentDescription, badge | click/focus/disabled | один отдельный icon-button container |
| `BottomNavigation` | visible destinations/order | select/reorder visibility | compact navigation |
| `NavigationRail` | visible destinations/order | select/focus | medium+ navigation |
| `AlarmGrid` | immutable alarm list, width constraints | empty/one/two/three columns | layout-only grid |
| `AlarmCard` | one AlarmUiState | enabled/disabled, click/menu | independent vertical tile |
| `AlarmTimeDisplay` | local time, 12/24h, AM/PM | style/font-scale/locale | isolated time typography container |
| `AlarmPeriod` | AM/PM marker | visible/hidden | tiny lower-right label |
| `AlarmCardMenu` | alarm ID | open/edit/delete | top-end overflow button, independent z-order |
| `AlarmSwitch` | checked state | enable/disable | separate semantic switch in card bottom |
| `AlarmEditor` | AlarmDraft | validate/save/cancel | form draft, survives nested choices |
| `ClockModeControl` | globe/list/combined | mode selection | compact pictogram segmented control |
| `GlobeViewport` | bounds, renderer surface | rotate/pinch/zoom | clipped bounded viewport; sphere cannot exceed it |
| `GlobeRenderer` | timestamp, coordinates, markers | drag/pinch/scrub/hit | renderer implementation isolated behind interface |
| `RendererStatus` | actual renderer capability | 3D/2D/unavailable | truthful capability indicator |
| `GlobeTimeScrubber` | UTC instant/range | time change | independent input container |
| `CityStrip` | selected/saved cities | select/remove/scroll | horizontally scrolling compact companion |
| `CityList` | city rows | search/filter/select | vertical list or side pane |
| `CityRow` | city, IANA zone, local time | select/favorite/home | isolated row with fixed text/time zones |
| `CityDetailSheet` | city detail | favorite/set-home/back | nested DownMenu content |
| `TimeDisplay` | ZonedDateTime/format/style | digital/analog/hybrid | shared reusable time renderer |
| `AnalogClockFace` | time, dial config | tick/reduce motion | isolated circular face |
| `ClockHands` | hour/minute/optional second | step/sweep | separate renderer layer |
| `HybridClock` | face + digital time | local style | composed face and TimeDisplay |
| `TimerGrid` | timer list | grid/empty | layout component |
| `TimerCard` | TimerUiState | running/paused/finished | single timer container |
| `TimerTimeDisplay` | remaining/total | countdown | isolated display |
| `TimerProgress` | progress fraction | determinate/complete | independent track/bar |
| `TimerControls` | state-specific callbacks | start/pause/reset/stop | action row |
| `TimerEditor` | TimerDraft | validate/save | own draft state |
| `TimerCompletion` | timer ID/result | repeat/dismiss | modal/completion container |
| `StopwatchReadout` | elapsed duration | running/paused | hero time container |
| `StopwatchControls` | enabled actions | start/pause/lap/reset/save | circular/primary action group |
| `LapList` | lap list | empty/scroll | scroll container |
| `LapRow` | lap number/split/delta | best/worst | isolated metric row |
| `LapMetrics` | best/worst/average | empty/value | summary cards |
| `WakeFocusCard` | candidate window/status | provisional/partial/no-data | primary wake surface |
| `WakeWindow` | earliest/latest/candidate | range state | separate timeline object |
| `WakeInputStatus` | source/coverage/active components | missing/available | compact state rows |
| `SleepMetricCard` | value/label/status | data/no-data | independent metric surface |
| `SleepChart` | synthetic or real permitted observations | empty/loading/ready | chart container |
| `SleepSessionRow` | date/start/end/source | select/delete | independent history row |
| `SettingsSectionList` | section definitions | selected/search | navigation list |
| `SettingsDetail` | one section state | controls/edit | bounded details pane |
| `SettingRow` | label/control | state changes | separate row container, no long descriptive copy |
| `SwitchControl` | checked/label | toggle | accessible independent component |
| `SegmentedControl` | options/selection | select | reusable mode control |
| `ThemePalettePicker` | palette tokens | live preview/select | palette selector sheet |
| `WidgetGallery` | widget instances | selection | adaptive grid |
| `WidgetInstance` | one per-instance config | preview/selected/size | independent widget tile |
| `WidgetPreview` | size/style/data | digital/analog/hybrid | renderer in bounded preview box |
| `WidgetConfigurator` | one instance draft | size/style/opacity/fields | stable DownMenu content while editing |
| `NotificationFilters` | category/read filter | filter | controls row |
| `NotificationItem` | notification data | read/unread/open | isolated card/row |
| `NotificationActions` | bulk callbacks | mark/clear | icon action group |
| `DownMenuHost` | stack/detent/focus/insets | drag/nested/back/dismiss | single reusable bottom sheet host |
| `Icon` | semantic icon name | enabled/disabled | vector in own intrinsic container |
| `ActionButton` | text/icon/callback | enabled/loading | reusable click surface |

## Native composition rules

- Screen composables arrange the components and collect a state holder; they do not implement domain logic.
- For example, `AlarmScreen` composes `AlarmGrid`, and each `AlarmCard` composes `AlarmTimeDisplay`, `AlarmCardMenu`, `AlarmSwitch`. Each receives immutable props and event lambdas.
- A component's `Modifier` is applied by its parent; child must not silently claim the whole screen bounds.
- Use stable keys for list children. Keep form drafts in ViewModel/state holder, not only in a destroyed sheet composable.
- Keep hit targets at least 48 dp. A 42 px icon surface in a browser preview does not authorize 42 dp native hit target.
- No random shape decorations; shape role comes from `DESIGN_TOKENS.json`.

## Current HTML marker coverage

The one-file mockup marks the shell, action icons/buttons, nav, screen host, alarms/cards/time/toggles, timer cards, globe viewport/renderer, city rows, stopwatch readout/laps, wake states, sleep metrics, settings rows/controls, widget previews and notification items with `data-component`. These attributes are inspection hooks; they are not native code or an Android architecture by themselves.
