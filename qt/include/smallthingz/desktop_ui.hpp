// SPDX-License-Identifier: MIT
#pragma once
#include "desktop_theme.hpp"
#include "sharp_style.hpp"
#include "tooltip.hpp"
#include <memory>

namespace smallthingz {

// One process-lifetime desktop UI policy. Construct after QApplication and
// before any top-level widgets. Apps own preferences, content and behavior.
class DesktopUi final : public QObject {
 std::unique_ptr<DesktopTheme> theme_;
 bool eventFilter(QObject* object,QEvent* event)override{
  if(object==qApp&&event->type()==QEvent::ApplicationPaletteChange)
   refreshTooltipPalette(qApp->palette());
  return QObject::eventFilter(object,event);
 }
public:
 explicit DesktopUi(QApplication& app,DesktopThemeOptions options={}) {
  if(!dynamic_cast<SharpMenuStyle*>(app.style()))
   app.setStyle(new SharpMenuStyle(QStyleFactory::create(app.style()->objectName())));
  theme_=std::make_unique<DesktopTheme>(std::move(options));
  refreshTooltipPalette(app.palette());
  app.installEventFilter(this);
  theme_->trackStyles();
 }
 void setThemeMode(ThemeMode mode){theme_->setThemeMode(mode);}
 ThemeMode themeMode()const{return theme_->themeMode();}
};
} // namespace smallthingz
