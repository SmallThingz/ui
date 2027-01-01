# Exact header-only native KDE palette backend. Safe for repeated inclusion
# in a consuming CMake tree without including the full Widgets project.
if(TARGET SmallThingz::NativeTheme)
    return()
endif()
if(NOT TARGET Qt6::Widgets)
    find_package(Qt6 REQUIRED COMPONENTS Widgets)
endif()
# Native palette fallback on Linux reads real KDE config through the
# maintained installed system library. Propagate its headers/link ABI.
add_library(smallthingz_native_theme INTERFACE)
add_library(SmallThingz::NativeTheme ALIAS smallthingz_native_theme)
target_include_directories(smallthingz_native_theme INTERFACE "${CMAKE_CURRENT_LIST_DIR}/include")
target_link_libraries(smallthingz_native_theme INTERFACE Qt6::Widgets)
if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
    find_package(KF6Config 6.23 REQUIRED)
    target_compile_definitions(smallthingz_native_theme INTERFACE SMALLTHINGZ_NATIVE_KCONFIG=1)
    target_link_libraries(smallthingz_native_theme INTERFACE KF6::ConfigCore)
endif()
