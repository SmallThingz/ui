# SPDX-License-Identifier: MIT
# App qmake project owns the C ABI include path, target/link and package configuration.
QT += widgets dbus
CONFIG += link_pkgconfig
PKGCONFIG += libsystemd
SOURCES += "$$PWD/main.cpp"
HEADERS += "$$PWD/clipboard_pane_lease.hpp" "$$PWD/codex_attachment_store.hpp" \
           "$$PWD/file_drop.hpp" "$$PWD/frame_retirement.hpp" "$$PWD/keys.hpp" \
           "$$PWD/notification_router.hpp" "$$PWD/overview_preview.hpp" \
           "$$PWD/overview_scroll_style.hpp" "$$PWD/page_stack.hpp" "$$PWD/wayland_trim.hpp"
