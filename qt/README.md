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
| `widgets.hpp` | `Panel(Surface::Content)`, `Side` or `Chrome` paints with the active palette and the default shared grain. Content uses the background recipe. Side and Chrome use the foreground recipe. Add children through `box()`. |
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
For two-line rows, install `new smallthingz::SummaryDelegate(list)` with
`list->setItemDelegate()`. Set the title and icon normally and put the
second line in `smallthingz::SummaryDelegate::Subtitle`.
