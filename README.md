# SmallThingz UI

## Contributing from any app

**Every app that uses SmallThingz UI can contribute directly to this repository.**
Anyone working on a consuming app with repository write access can push UI
changes straight to `main`. No app-specific branch or pull request is required.

1. Start from the latest `main` in [SmallThingz/ui](https://github.com/SmallThingz/ui).
2. Make and test the UI changes here. Keep app logic in the consuming app.
3. Push directly to `main`. Merge any outstanding UI branches into `main` so
   all apps can use the same code.
4. If the app uses a submodule, update its pin to the tested commit on `main`.

## Desktop

Run `./qt/preview` with CMake, a C++17 compiler and Qt 6 Widgets.

```cmake
add_subdirectory(path/to/ui)
target_link_libraries(my_app PRIVATE SmallThingz::Widgets)
```

[Qt controls and examples](qt/README.md)

## Android

Open this folder in Android Studio with JDK 21, SDK 37 and Python 3. Run `./gradlew assembleDebug`.

In your app’s `settings.gradle`, point the module to this checkout.

```groovy
include ':native-ui'
project(':native-ui').projectDir = file('../ui')
```

Add `implementation project(':native-ui')` to the app’s dependencies.
Use `setNativeContentView` for the screen and `nativePanel` for raised sections.

[First screen](docs/quickstart.md) · [Controls](docs/reference-guide.md) · [Appearance](docs/appearance-controls.md)

## Android application adapters

Android subprojects include only shared controls by default. Set
`uiApplications=mykb` in the consuming project's gradle.properties to use
the keyboard and its emoji data. For several adapters use a comma-separated
list. Put app-specific code, resources and assets together under
`applications/<name>/src/main`. Keep host code that depends on an app's
model in that app's `host` directory and compile it in the app target.
Use `-PuiApplications=all` for the standalone cross-app test suite only.
