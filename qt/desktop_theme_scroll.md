# Header-only desktop theme and thin scroll style

These Qt Widgets components were moved from MyVid (MIT; see
`licenses/MyVid-MIT.txt`). They are opt-in, not global defaults for every
application. Existing `Surface` roles and `compact()` remain unchanged.

* `smallthingz::DesktopTheme` follows the native Qt palette and icon theme.
  Explicit KDE icon preference and standalone MyWM palette fallback retain
  the original event-driven behavior. `DesktopThemeOptions` lets a caller
  opt into additional named local popup stylesheet refresh on an actual
  palette/font change; it does not impose MyVid-specific widget names.
  Construct after QApplication; call `trackStyles()` once after initial
  application stylesheet setup.
* `smallthingz::ThinScrollStyle` uses native scrollbar input and hit
  semantics with six-logical-pixel glossy palette-derived paint. Install
  explicitly using `installThinScrollStyle(app)` or opt into the proxy;
  ordinary native views need not use it. Do not stack it blindly with a
  per-widget unrelated proxy.
* MyVid's existing frosted overlays remain app-specific: its active media
  pixels, alpha values, GL paths and native renderer are not changed by this
  shared theme/scroll extraction.

The theme_scroll target is a separate offscreen CTest target. It exercises exact
thumb geometry/live palette and production ThemeChange dispatch when one
handler synchronously destroys itself and a later recipient. It requires no
video or devices.


### Standard application entry point

For Qt Widgets applications using ordinary desktop chrome, include
`<smallthingz/desktop_ui.hpp>` and construct the shared controller immediately
after `QApplication app(argc, argv);`:

    smallthingz::DesktopUi ui(app);

Its lifetime covers all windows, including dialogs and platform palette
transitions. Do not add a second palette watcher, hardcoded app palette, or
tooltip theme. The default System mode respects the configured Qt platform
theme; the owned MyWM portal uses the complete KDE fallback only when valid.
Apps that expose an appearance choice may call
`ui.setThemeMode(smallthingz::ThemeMode::Light)` or Dark/System; persistence
remains the app's responsibility. The explicit mode is derived from the system
palette and preserves its accent, not an independent application palette.

Applications providing custom rendering (such as video UI) may continue using
their existing explicit DesktopTheme options instead of installing SharpMenuStyle.

### Native chrome and cache revision

For an app retaining its native Qt chrome, set
`options.stylePolicy = smallthingz::DesktopStylePolicy::Native` before constructing
`DesktopUi`; the default remains `Sharp`. This does not disable theme following or
tooltip palette correction. Custom drawing (terminal glyphs/media pixels) remains
app-owned and must not be recolored by this option.

Apps with private themed-icon or layout caches can supply `options.onRevision`
(a callback taking `smallthingz::EffectiveThemeRevision`). The process-lifetime
controller starts at revision zero without an initial callback. Initialize caches
from the current effective theme after constructing it. Later notifications are
coalesced from actual Qt palette, font, icon names and search paths; the callback
flags identify what changed and the revision increases only for a distinct
observed effective state. Rewriting settings with the same effective value or
selecting an already active mode does not invalidate caches. The callback runs on
the UI thread; keep it lightweight and avoid a second palette or filesystem
watcher. The controller cancels queued notifications on destruction. Without an
observer, no revision history is needed and the existing behavior is unchanged.

Widgets constructed after DesktopUi can use
`ui.observeRevision(owner, callback)` for the same coalesced effective state.
Registration is UI-thread only, has no initial delivery, and replaces the one
callback for that owner. Passing an empty callback unregisters it; destroying
the owner automatically retires it. If a callback replaces another subscription
during dispatch, that replacement starts with the next revision. Late
observation starts lazily and stops when the last late owner leaves (unless
the construction-time option is active); no new watcher or polling timer.

System configuration changes and Qt platform theme/palette/font events are
observed automatically. A direct static `QIcon::setThemeName`, `setThemeSearchPaths`
or fallback setter does not promise a platform ThemeChange notification. After
an app-owned programmatic icon setter, call `ui.observeIconThemeChange()` to
request the same coalesced comparison; if Qt already notified the controller,
this is a no-op. No polling or new platform hook is required.

### Custom tooltip surface (optional)

When an application already has a distinct native menu surface, supply
`options.tooltipPalette` before constructing `DesktopUi`. This pure resolver
accepts the effective `QPalette` and color group and returns valid
`smallthingz::TooltipPaletteColors {base, text, edge}`. It must not capture
a style pointer or short-lived widget. Shared code starts from the effective
palette and assigns the corresponding Window/ToolTipBase, WindowText/ToolTipText
and Mid roles, consistently for the three groups. The provider remains usable
when Qt wraps the application style with `QStyleSheetStyle`; style identity is
not used to discover it. Other applications retain their existing defaults.

If the app intentionally changes its global stylesheet after initialization,
call `ui.refreshTooltips()` once afterward. The shared controller handles live
palette changes and reapplies the explicit provider after its palette/font
QSS repolish; identical effective roles do not write the tooltip palette.
No second watcher or per-revision app palette loop is needed. The existing
Qt theme fixture supports `--tooltip-provider-only` to verify actual wrapped
stock Qt tooltip pixels and palette transitions without repeating unrelated
checks.
