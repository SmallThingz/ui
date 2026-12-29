# Android quickstart

Open the repository root in Android Studio. Select JDK 21 for Gradle, install Android SDK Platform 37 and Build Tools 37, and put `python3` on your path. Point `ANDROID_HOME` or `local.properties` (`sdk.dir`) at the SDK.

This project builds an Android library. Run an app that uses it to see the controls.

```sh
./gradlew -PuiApplications=all assembleDebug testDebugUnitTest
```

Find the AAR in `build/outputs/aar/` and test results in `build/reports/tests/testDebugUnitTest/index.html`.

## Add to an app

With the library in `../ui` relative to the app project, add this to `settings.gradle.kts`.

```kotlin
include(":native-ui")
project(":native-ui").projectDir = file("../ui")
```

Use Gradle 9.7.1, Android Gradle Plugin 9.4.0 and Kotlin 2.3.0 in the host build. The library inherits the host plugins. Set `android.useAndroidX=true` in the host’s `gradle.properties`. Use compile SDK 37, min SDK 28 or higher, and JVM 17 bytecode. In `app/build.gradle.kts` add the dependency.

```kotlin
dependencies { implementation(project(":native-ui")) }
```

## Screen

Use `NativeDefaultLightHostTheme` in values and `NativeDefaultAmoledHostTheme` in values-night. In `app/build.gradle`, add `apply from: project(':native-ui').file('gradle/native-screen.gradle')` to check screen hosts, color literals and custom highlights during builds.

```kotlin
import smallthingz.ui.components.*

val ui = NativeUiAppearance.Default
val colors = ui.resolveColorScheme(this, NativeThemeMode.SYSTEM.isDark(resources.configuration))
section.nativePanel(colors)
setNativeContentView(root, colors, ui)
```

Use the page for the window background and the panel for a raised section. Both follow the palette and grain settings.

## Toggle and selector

Call this once on a vertical `LinearLayout`. Pass localized labels. The callbacks accept a change by binding it back to the control.

```kotlin
import android.widget.LinearLayout
import smallthingz.ui.common.*

fun LinearLayout.addPreferences(alerts: String, list: String, grid: String): AutoCloseable {
    val theme = ControlTheme.resolve(context)
    var state = ToggleState(alerts, checked = false, enabled = true)
    lateinit var toggle: ToggleRow
    toggle = ToggleRow(context, state, theme) { checked ->
        state = state.copy(checked = checked)
        toggle.bind(state, theme)
    }
    addView(toggle.view)

    val modes = listOf(SegmentOption("list", list), SegmentOption("grid", grid))
    lateinit var selector: SegmentedSelector<String>
    selector = SegmentedSelector(context, theme, modes, "list") { mode ->
        selector.bindSelection(mode, theme)
        true
    }
    addView(selector.view)
    return AutoCloseable { selector.close(); toggle.close() }
}
```

Keep the returned handle and call `close()` in `onDestroyView()` or `onDestroy()`. The example keeps state for one view lifetime. Store accepted values in your app to restore them after rotation. See [control bindings](reference-guide.md#control-bindings).

## One owner for a native screen

Start with `smallthingz.ui.common.ScreenControls`. It resolves the palette,
sets the window and page backgrounds, and owns controls and dropdowns.
Use the theme selector for System, Light and Dark. It adapts to the available
width. Avoid building another mode switch or supplying separate text colors.

```kotlin
private var controls: ScreenControls? = null

fun showSettings() {
    controls?.close()
    val ui = ScreenControls(this, readMode())
    controls = ui
    val selector = ui.themeSelector(::readMode) { accepted ->
        saveMode(accepted)
        window.decorView.post { if (!isDestroyed) showSettings() }
    }
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(selector)
        addView(ui.group(ui.toggle("History", historyEnabled, ::setHistory)))
    }
    ui.install(root)
}

override fun onDestroy() {
    controls?.close()
    super.onDestroy()
}
```

Read and save `NativeThemeMode` synchronously. Use `text` for labels, `field`
for input, `row` for lists, `action` for toolbar icons, `button` for commands
and `segments` for other choices. For articles pass `singleLine = false`.
