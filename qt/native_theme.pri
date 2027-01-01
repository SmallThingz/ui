# Header-only Qt native KDE palette backend (Linux system KF6ConfigCore).
# Arch provides no pkg-config or qmake module for KConfigCore; these are the
# exact public include/link paths exported by its supported CMake target.
linux {
    DEFINES += SMALLTHINGZ_NATIVE_KCONFIG=1
    INCLUDEPATH += /usr/include/KF6/KConfig /usr/include/KF6/KConfigCore
    LIBS += -lKF6ConfigCore
}
