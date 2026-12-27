QT += widgets
CONFIG += c++17
INCLUDEPATH += "$$PWD/include"
SOURCES += "$$PWD/surfaces.cpp" "$$PWD/controls.cpp" "$$PWD/mail.cpp" \
           "$$PWD/pane.cpp" "$$PWD/properties.cpp" "$$PWD/task_status.cpp"
HEADERS += $$files("$$PWD/include/smallthingz/*.hpp") "$$PWD/mail_widths.hpp"
