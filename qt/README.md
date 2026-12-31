# SmallThingz Widgets

Run `./qt/preview` from the repository root. Select a widget and switch between System, Light and Dark. Use `./qt/preview --smoke` to render all six examples offscreen.

Requires C++17, Qt 6 Widgets and CMake. The root project uses CMake 3.21+ and Qt 6.3+. The standalone `qt/` project uses CMake 3.16+. Set `CMAKE_PREFIX_PATH` to your Qt installation if CMake cannot find it.

## Add to an app

For an existing target named `app` and a checkout at `vendor/ui`, link the widgets target.

```cmake
add_subdirectory(vendor/ui)
target_link_libraries(app PRIVATE SmallThingz::Widgets)
```

To omit BetterMail, add `vendor/ui/qt` instead. Neither form builds examples or tests in a parent project. With qmake, use `include(vendor/ui/qt/widgets.pri)`.

```cpp
#include <smallthingz/ui.hpp>
#include <smallthingz/desktop_ui.hpp>

int main(int argc, char **argv)
{
    QApplication app(argc, argv);
    smallthingz::DesktopUi desktop(app);
    auto form = new smallthingz::PropertiesForm;
    form->addField("&Name", new QLineEdit);
    smallthingz::Pane pane("Profile", form);
    pane.show();
    return app.exec();
}
```

## API

Use namespace `smallthingz`. Include `<smallthingz/ui.hpp>` for common widgets or include the individual headers.

| Header | Use |
|---|---|
| `widgets.hpp` | `Panel(Surface::Content)`, `Side` or `Chrome` paints with solid colors from the active palette. Content uses the background recipe. Side and Chrome use the foreground recipe. Add children through `box()`. |
| `widgets.hpp` | `IconButton(label, themeName, fallback)` and `systemIcon` use palette-aware symbols for common actions, then the desktop theme or Qt fallback. DesktopUi draws flat buttons. Set `smallthingzPrimary` to true on the primary text button. `actionsFor(host)` shares commands with shortcuts. |
| `pane.hpp` | `Pane(title, content)` owns its content. Add controls to `header()`. Scroll areas keep their own bars. |
| `properties.hpp` | `addField(label, editor)` takes ownership. `addValue(label, text)` displays selectable read-only text. |
| `task_status.hpp` | `setMessage(text)` enables explicit copying. `setProgress(done, total)` shows progress. `clearProgress()` hides it. |
| `mail.hpp` | `MailList` renders a Qt model with folder or message roles. See [mail_example.cpp](mail_example.cpp). |
| `desktop_ui.hpp` | Optional. Construct one `DesktopUi` after `QApplication` and before windows. Use `setThemeMode(ThemeMode::System)`, `Light` or `Dark`. |

Link app adapters separately.

| CMake target | Guide |
|---|---|
| `SmallThingz::CentralPanel` | [Device panel](applications/central/README.md) |
| `SmallThingz::MyVidChrome` | [Player controls](applications/myvid/README.md) |
| `SmallThingz::BetterMailDesktop` | [Mail presentation](../native/applications/bettermail/README.md) |

## Build and test

Open the root `CMakeLists.txt` in Qt Creator and run `showcase`, or use the shell.

```sh
cmake -S . -B build/qt
cmake --build build/qt --parallel 2
ctest --test-dir build/qt --output-on-failure
```

See [showcase.cpp](showcase.cpp), [theme and scrollbars](desktop_theme_scroll.md) and [desktop bindings](../docs/desktop.md).

Keep the [Apache license](../LICENSE.txt), [MyTed notice](include/smallthingz/LICENSE-myted), [MyVid notice](licenses/MyVid-MIT.txt) and source notices when distributing the corresponding files.

Use `compactForm(form)` after attaching a QFormLayout to its parent.
For settings with custom field policy or margins, construct FormRows(parent);
when adding to an existing outer layout, use FormRows(metricContext, nullptr)
then addLayout. Only logical row spacing follows the metric widget’s font/style. Use plainTextNote
for wrapped, noninteractive literal explanatory text. TextActionButton
provides shared glyph styling with native QPushButton text behavior;
textActionButton(context, label, iconName, fallback, callback, parent) binds a
callback to its actual QObject context, without requiring a second theme owner.
For two-line rows, install `new smallthingz::SummaryDelegate(list)` with
`list->setItemDelegate()`. Set the title and icon normally and put the
second line in `smallthingz::SummaryDelegate::Subtitle`.

For icon-only command bars use IconButton(label, name, fallback,
IconButton::MetricRole::Toolbar, parent). It follows the MyFM chrome's shared
logical toolbar icon and exact plain icon-only hit square as platform style or
font changes, with a keyboard-focusable toolbar action. Native text/menu buttons
retain their extra geometry. The
existing constructor retains Compact for inline/settings actions. Choose the
role at construction so its geometry and focus semantics stay consistent. Do not
hardcode an icon pixel size or multiply device pixel ratio into the layout.
Use ChromeToolBar(title, parent) for a native QAction command bar; its
logical icon size follows font/style changes without replacing attached actions.
For an app-specific sidebar/tab control, obtain
chromeMetricsFor(sidebar, toolbar) from <smallthingz/chrome_metrics.hpp>.
The same recipe yields toolbar, Places and tab metrics; the native Qt layout
still owns spacing and scale. SummaryDelegate uses compact one/two-line height fitted to actual bold/normal text, small icon gaps and the proper disabled icon mode. FlatHeader gives a continuous palette
header while retaining native sort/resize behavior. IconButton::setSymbol
updates dynamic actions only when their symbol changes. Qt's vector icon engine handles
physical DPI scaling. The offscreen test executable accepts
--desktop-metric-roles-only for focused layout and render checks.


## Shared desktop layout standards

Use one DesktopUi per QApplication and the live palette for ordinary controls,
not per-application color tables, style sheets or duplicate theme watchers.
Choose Content, Side and Chrome surfaces deliberately; prefer CompactLayoutMetrics for small consistent gaps and avoid nested duplicative margins. let Qt own font, focus,
action state and native layout geometry. Use spacing(widget) for related content
and form rhythm, chromeMetricsFor for toolbar/sidebar/tab icons, SummaryDelegate
for two-line lists, and FlatHeader for continuous native sortable headers.
Keep vector icons logical (Qt owns physical DPR); keep accessible labels on
icon-only actions. Use a native command bar or Toolbar IconButton for commands,
Compact for inline/settings actions, and TextActionButton when text is useful.
Use FormRows where layout policy is custom; leave margins and field growth to
the layout owner rather than hardcoding all applications to one pixel size.
Use plainTextNote only for genuinely useful explanations, never to duplicate an
icon/state already conveying the information. For an empty, loading or error
surface use StatusSurface with caller-provided coherent glyph, short title,
optional concise detail and at most one genuine primary action. Passive
empty states need no fabricated action; loading may be icon/progress only with
an accessible description. Keep the latest callback bound without repainting
unchanged state. Normal rows remain dense, while a centered status composition
has its own modest breathing room and scrolls on narrow windows.

Retain widget/action identities while content changes, update only affected
rows or state, and let unchanged symbol bindings remain unchanged. Do not
install per-app poll timers or repaint loops for idle controls. Keep actual
application presentation in qt/applications/<app> or native/applications/<app>,
with the app host owning persistence, business actions and transport callbacks.
Avoid a second copy of toolkit primitives in a consumer; extend the shared
module when a real reusable component is missing. Validate native layouts and
interaction at normal and enlarged font metrics, 1x/1.5x/2x scale, and
disabled/RTL states when relevant before changing the consumer pin.


**Progressive content:** leave ready list rows, preview metadata and controls in the
normal layout. Bind `StatusSurface(StatusPlacement::Inline)` with
`StatusKind::Partial` for an independent pending region; only use centered
empty/loading/error presentation where there is actually no ready content.
`PreviewPlaceholder` gives a temporary static body region without an animation
clock or input interception. Start background work after immediate selection or
navigation; the owning app cancels/ignores old generations, not the widget.
