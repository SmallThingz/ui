# Desktop bindings

## A native Qt application's shared UI entry point

Construct one DesktopUi after QApplication and before top-level widgets.
The library owns the configured system palette, live icon/font changes,
shared sharp controls and tooltip policy; apps keep their preferences and
content. Do not install an app-specific palette or an additional KDE file
watcher. Select the native Qt style only when a deliberate platform-native
chrome is needed.

~~~cpp
#include <QApplication>
#include <QWidget>
#include <smallthingz/desktop_ui.hpp>
#include <smallthingz/widgets.hpp>

int main(int argc, char **argv) {
    QApplication app(argc, argv);
    smallthingz::DesktopUi ui(app);
    QWidget window;
    // Theme changes are managed by DesktopUi. Owner-scoped observers are only
    // needed for app-owned cached graphics or geometry, not ordinary controls.
    ui.observeRevision(window, [&window](smallthingz::EffectiveThemeRevision change) {
        if (change.paletteChanged || change.iconsChanged || change.fontChanged)
            window.update();
    });
    window.show();
    return app.exec();
}
~~~

Use the shared Panel, SummaryDelegate, IconButton, scroll and menu controls
instead of duplicating per-app style sheets. Read widget palette roles inside
paintEvent, rather than remembering a hardcoded foreground. ThemeMode and
DesktopUi::setThemeMode cover explicit Light/Dark/System selection; the app
may persist the selected mode. DesktopThemeOptions::stylePolicy can select
DesktopStylePolicy::Native while preserving centralized palette/icon/tooltips.
Revision observation is owner-scoped and coalesced; ordinary controls do not
need to subscribe. All current library controls remain usable without Kotlin
runtime or an Android dependency.

## Generated primitives

NativeScreenSpacing and MaterialRoundedPaths remain authoritative. Export
during development or packaging. Neither desktop target needs a Kotlin runtime.
Use the 24-unit Close path with a winding fill and the current foreground or
destructive action color. Cache geometry only. In Qt, pass the current widget
palette brush to QPainter::fillPath in paintEvent. Qt handles device scaling.
Use smallthingz::closePath() in Qt. The SmallThingz alias supports existing WM callers.
Distribute LICENSE.txt with the bindings.

From this repository with mywm alongside it, check both consumers with

```sh
tmp=$(mktemp -d)
python3 scripts/export_desktop.py qt > "$tmp/shared.hpp"
c++ -std=c++17 -I"$tmp" tests/desktop_close.cpp $(pkg-config --cflags --libs Qt6Gui) -o "$tmp/check"
"$tmp/check"
python3 scripts/export_desktop.py rust | cmp - ../mywm/src/ui/shared.rs
```

The exporter supports only the current single winding contour and literal
spacing values. Review the exporter when the Kotlin representation changes.
