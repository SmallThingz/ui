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
public:
 explicit DesktopUi(QApplication& app,DesktopThemeOptions options={}) {
  ChromePalette::nativeRolePalette=options.nativePaletteRoles;
  if(options.nativePaletteRoles&&!options.tooltipPalette)
   options.tooltipPalette=[](const QPalette& p,QPalette::ColorGroup g){
    return TooltipPaletteColors{p.color(g,QPalette::ToolTipBase),p.color(g,QPalette::ToolTipText),p.color(g,QPalette::Mid)};
   };
  if(options.stylePolicy==DesktopStylePolicy::Sharp&&!dynamic_cast<SharpMenuStyle*>(app.style()))
   app.setStyle(new SharpMenuStyle(QStyleFactory::create(app.style()->objectName())));
  theme_=std::make_unique<DesktopTheme>(std::move(options));
  theme_->refreshTooltips();
  QObject::connect(&app,&QGuiApplication::paletteChanged,this,[this](const QPalette&){
   theme_->refreshTooltips();
   theme_->observeNativePaletteChange();
  });
  theme_->trackStyles();
 }
 void setThemeMode(ThemeMode mode){theme_->setThemeMode(mode);}
 ThemeMode themeMode()const{return theme_->themeMode();}
 quint64 themeRevision()const{return theme_->themeRevision();}
 // Owner-scoped late registration; same effective revision as options.onRevision.
 void observeRevision(QObject& owner,std::function<void(EffectiveThemeRevision)> callback){
  theme_->observeRevision(owner,std::move(callback));
 }
 void observeIconThemeChange(){theme_->observeIconThemeChange();}
 // After intentionally installing an application stylesheet, refresh the
 // same stored resolver once. Live palette/font changes are managed here.
 void refreshTooltips(){theme_->refreshTooltips();}
};
} // namespace smallthingz
