# Header-only Qt native KDE palette backend; Linux/Arch system KConfigCore.
# Exact installed KF6::ConfigCore public includes and dynamic link name.
# Consumers append these only for native palette owners and declare kconfig.
SMALLTHINGZ_NATIVE_THEME_CXXFLAGS ?= -DSMALLTHINGZ_NATIVE_KCONFIG=1 -I/usr/include/KF6/KConfig -I/usr/include/KF6/KConfigCore
SMALLTHINGZ_NATIVE_THEME_LIBS ?= -lKF6ConfigCore
