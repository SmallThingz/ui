// SPDX-License-Identifier: MIT
// Copyright (c) 2026 ItsMeSamey
// Source provenance: MyVid (MIT); see qt/licenses/MyVid-MIT.txt.
#pragma once
#include <QtWidgets>
#include "system_palette.hpp"
#include <memory>
#include <utility>
#include <algorithm>

namespace smallthingz {
namespace detail {
// ThemeChange is synchronous: arbitrary widget handlers can destroy this
// button or another button from the snapshot. Fence all recipients before
// the first send and recheck after each handler before touching it again.
inline void refreshIconThemeButtons(){
 QList<QPointer<QAbstractButton>> buttons;
 for(auto* widget:QApplication::allWidgets())
  if(auto* button=qobject_cast<QAbstractButton*>(widget))buttons.append(QPointer<QAbstractButton>(button));
 for(const auto& button:buttons){
  if(!button)continue;
  QEvent changed(QEvent::ThemeChange);QCoreApplication::sendEvent(button.data(),&changed);
  if(button)button->update();
 }
}
} // namespace detail
enum class ThemeMode { System, Light, Dark };

struct DesktopThemeOptions {
 QStringList refreshedPopupNames;
 QStringList standaloneDesktopNames{QStringLiteral("mywm")};
};

// Qt's configured platform theme owns the live application palette.
// An installed, explicitly configured KDE icon theme takes precedence over
// GTK's Wayland fallback icon name. Only a standalone session may read KDE
// palette roles; never install an application-specific light/dark palette.
class DesktopTheme final : public QObject {
 std::unique_ptr<QFileSystemWatcher> watcher;
 std::unique_ptr<QTimer> debounce;
 QStringList configDirs;
 DesktopThemeOptions options;
 QString path;
 QPalette native,stylePalette;
 QFont styleFont;
 ThemeMode mode=ThemeMode::System;
 bool applying=false,ownedPalette=false,styleTracked=false,styleQueued=false,styleRefreshing=false,paletteFallback=false,iconOverride=false;
 void scheduleStyles(){
  if(styleRefreshing||styleQueued||(qApp->palette()==stylePalette&&qApp->font()==styleFont))return;
  styleQueued=true;
  QTimer::singleShot(0,this,[this]{
   styleQueued=false;if(qApp->palette()==stylePalette&&qApp->font()==styleFont)return;
   stylePalette=qApp->palette();styleFont=qApp->font();styleRefreshing=true;
   // Qt's QSS caches inherited roles/font. A live platform transition
   // can otherwise leave old text/hover colors in an already-open panel.
   // Re-polish only on actual app palette/font changes, not per frame.
   QList<QPair<QPointer<QWidget>,QString>> popups;
   for(auto* widget:QApplication::allWidgets())if(options.refreshedPopupNames.contains(widget->objectName())&&!widget->styleSheet().isEmpty())popups.append({widget,widget->styleSheet()});
   const auto global=qApp->styleSheet();if(!global.isEmpty())qApp->setStyleSheet({});
   for(auto& entry:popups)if(entry.first)entry.first->setStyleSheet({});
   if(!global.isEmpty())qApp->setStyleSheet(global);
   for(auto& entry:popups)if(entry.first)entry.first->setStyleSheet(entry.second);
   stylePalette=qApp->palette();styleFont=qApp->font();styleRefreshing=false;
  });
 }
 void paths(){
  for(const auto& dir:configDirs){
   const auto file=QDir(dir).filePath("kdeglobals");
   if(QFileInfo(dir).isDir()&&!watcher->directories().contains(dir))watcher->addPath(dir);
   if(QFileInfo(file).isFile()&&!watcher->files().contains(file))watcher->addPath(file);
  }
 }
 QString configuredIcons()const{
  auto roots=QIcon::themeSearchPaths();
  for(const auto& root:QStandardPaths::locateAll(QStandardPaths::GenericDataLocation,"icons",QStandardPaths::LocateDirectory))
   if(!roots.contains(root))roots.append(root);
  for(const auto& dir:configDirs){
   const auto file=QDir(dir).filePath("kdeglobals");
   if(!QFileInfo(file).isReadable())continue;
   QSettings settings(file,QSettings::IniFormat);settings.sync();
   const auto name=settings.value("Icons/Theme").toString().trimmed();
   if(name.isEmpty())continue;
   if(name=="."||name==".."||name.contains('/')||name.contains('\\'))return {};
   for(const auto& root:roots)if(QFileInfo(QDir(root).filePath(name+"/index.theme")).isFile()){
    if(roots!=QIcon::themeSearchPaths())QIcon::setThemeSearchPaths(roots);
    return name;
   }
   return {}; // Invalid explicit preference: native fallback.
  }
  return {};
 }
 void applyIcons(){
  const auto before=QIcon::themeName(),configured=configuredIcons();
  if(!configured.isEmpty()){
   if(!iconOverride||before!=configured)QIcon::setThemeName(configured);
   iconOverride=true;
  }else if(iconOverride){
   QIcon::setThemeName({});iconOverride=false;
  }
  if(before==QIcon::themeName())return;
  // Native icon engines re-resolve with the new theme key. Repaint the
  // existing controls/menus exactly on a real icon theme transition.
  detail::refreshIconThemeButtons();
 }
 void applyPalette(){
  auto system=native;
  const auto fallback=paletteFallback?SystemPalette::read(path,native):std::optional<QPalette>{};
  if(fallback)system=*fallback;
  const bool dark=system.color(QPalette::Window).lightness()<128;
  const bool transform=mode!=ThemeMode::System&&(mode==ThemeMode::Dark)!=dark;
  auto palette=system;
  if(transform){
   // An explicit application appearance is relative to the system palette.
   // Preserve the desktop selection/accent roles, never invent brand colors.
   for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
    for(int i=0;i<QPalette::NColorRoles;++i){
     const auto role=QPalette::ColorRole(i);
     if(role==QPalette::NoRole||role==QPalette::Highlight||role==QPalette::HighlightedText)continue;
#if QT_VERSION >= QT_VERSION_CHECK(6,6,0)
     if(role==QPalette::Accent)continue;
#endif
     auto color=system.color(group,role).toHsl();
     color.setHsl(color.hslHue(),color.hslSaturation(),255-color.lightness(),color.alpha());
     palette.setColor(group,role,color);
    }
   }
  }
  const bool nextOwned=fallback.has_value()||transform;
  if((nextOwned||ownedPalette)&&qApp->palette()!=palette){
   QScopedValueRollback<bool> guard(applying,true);
   qApp->setPalette(palette);
  }
  ownedPalette=nextOwned;
 }
 void apply(){
  applyIcons();paths(); // system settings may be atomically replaced
  applyPalette();
 }

public:
 // Connect once after the application's initial style setup. The native
 // palette stays owned by Qt; only stylesheet caches are refreshed.
 void setThemeMode(ThemeMode value){
  if(mode==value)return;
  mode=value;applyPalette();
 }
 ThemeMode themeMode()const{return mode;}
 void trackStyles(){
  if(styleTracked)return;
  styleTracked=true;
  stylePalette=qApp->palette();styleFont=qApp->font();
  QObject::connect(qApp,&QGuiApplication::paletteChanged,this,[this]{scheduleStyles();});
  QObject::connect(qApp,&QGuiApplication::fontChanged,this,[this]{scheduleStyles();});
 }
 explicit DesktopTheme(DesktopThemeOptions value={}):options(std::move(value)){
  const auto desktop=qEnvironmentVariable("XDG_CURRENT_DESKTOP").toLower();
  const auto desktops=desktop.split(':');
  const bool standalone=desktop.isEmpty()||std::any_of(options.standaloneDesktopNames.cbegin(),options.standaloneDesktopNames.cend(),
   [&](const QString& name){return desktops.contains(name.toLower());});
  paletteFallback=SystemPalette::needsKdeFallback()||(qEnvironmentVariable("QT_QPA_PLATFORMTHEME").isEmpty()&&standalone);
  configDirs=QStandardPaths::standardLocations(QStandardPaths::GenericConfigLocation);
  const auto dir=QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation);
  if(!dir.isEmpty())path=QDir(dir).filePath("kdeglobals");
  native=qApp->palette();
  // Do not treat our transformed/fallback palette as the next native base.
  // Native changes still refresh the explicit mode against the newest roles.
  QObject::connect(qApp,&QGuiApplication::paletteChanged,this,[this](const QPalette& palette){
   if(applying||styleRefreshing)return;
   native=palette;
   applyPalette();
  });
  watcher=std::make_unique<QFileSystemWatcher>();debounce=std::make_unique<QTimer>();debounce->setSingleShot(true);
  QObject::connect(debounce.get(),&QTimer::timeout,this,[this]{apply();});
  auto changed=[this]{debounce->start(100);};
  QObject::connect(watcher.get(),&QFileSystemWatcher::fileChanged,this,changed);
  QObject::connect(watcher.get(),&QFileSystemWatcher::directoryChanged,this,changed);
  apply();
 }
};

} // namespace smallthingz
