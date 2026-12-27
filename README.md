# SmallThingz UI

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
