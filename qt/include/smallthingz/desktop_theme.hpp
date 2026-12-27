// SPDX-License-Identifier: MIT
// Copyright (c) 2026 ItsMeSamey
// Source provenance: MyVid (MIT); see qt/licenses/MyVid-MIT.txt.
#pragma once
#include <QtWidgets>
#include "system_palette.hpp"
#include "icon_theme.hpp"
#include "tooltip.hpp"
#include <memory>
#include <utility>
#include <algorithm>
#include <functional>
#include <optional>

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
// DesktopUi defaults to the existing shared sharp style. Native keeps the
// application's configured Qt platform style; theme and tooltip policy remain.
enum class DesktopStylePolicy { Sharp, Native };
struct EffectiveThemeRevision {
 quint64 revision=0;
 bool paletteChanged=false,iconsChanged=false,fontChanged=false;
};

struct DesktopThemeOptions {
 QStringList refreshedPopupNames;
 QStringList standaloneDesktopNames{QStringLiteral("mywm")};
 DesktopStylePolicy stylePolicy=DesktopStylePolicy::Sharp;
 // Optional, coalesced after effective Qt roles/icon identities/font settle.
 // No initial callback: consumers construct caches from the current theme.
 std::function<void(EffectiveThemeRevision)> onRevision;
 TooltipPaletteProvider tooltipPalette;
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
 QString path,lastConfiguredIcon;
 QPalette native,stylePalette;
 QFont styleFont;
 ThemeMode mode=ThemeMode::System;
 struct EffectiveTheme {
  QPalette palette;
  QFont font;
  QString iconName,fallbackName;
  QStringList iconRoots,fallbackRoots;
  static EffectiveTheme current(){return {qApp->palette(),qApp->font(),QIcon::themeName(),
   QIcon::fallbackThemeName(),QIcon::themeSearchPaths(),QIcon::fallbackSearchPaths()};}
  bool sameIcons(const EffectiveTheme& other)const{
   return iconName==other.iconName&&fallbackName==other.fallbackName&&
    iconRoots==other.iconRoots&&fallbackRoots==other.fallbackRoots;
  }
 };
 std::optional<EffectiveTheme> observedTheme;
 quint64 revision=0;
 bool revisionQueued=false;
 void scheduleRevision(){
  if(!observedTheme||revisionQueued)return;
  revisionQueued=true;
  QTimer::singleShot(0,this,[this]{
   revisionQueued=false;
   const auto current=EffectiveTheme::current();
   EffectiveThemeRevision change{revision+1,current.palette!=observedTheme->palette,
    !current.sameIcons(*observedTheme),current.font!=observedTheme->font};
   if(!change.paletteChanged&&!change.iconsChanged&&!change.fontChanged)return;
   observedTheme=current;revision=change.revision;
   // Copy before dispatch: consumer code may synchronously destroy its owner.
   auto callback=options.onRevision;callback(change);
  });
 }
 bool applying=false,ownedPalette=false,styleTracked=false,styleQueued=false,styleRefreshing=false,paletteFallback=false,iconOverride=false,applyingIcons=false;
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
   // Reapply the explicit app surface after stylesheet repolish, which can
   // replace the effective tooltip palette. No duplicate app watcher or
   // refresh for default consumers; identical roles perform no write.
   if(options.tooltipPalette)refreshTooltips();
   stylePalette=qApp->palette();styleFont=qApp->font();styleRefreshing=false;
  });
 }
 // Watch the exact file once it exists. If absent, watch its nearest
 // existing parent until creation (including a missing config directory).
 // Atomic replacement removes a Qt file watch, so rearm after each refresh.
 void paths(){
  QStringList files,dirs;
  for(const auto& dir:configDirs){
   const auto file=QDir(dir).filePath("kdeglobals");
   if(QFileInfo(file).isFile())files.append(file);
   else{
    QDir parent(dir);
    while(!parent.exists()&&parent.cdUp()){}
    if(parent.exists()&&!dirs.contains(parent.absolutePath()))dirs.append(parent.absolutePath());
   }
  }
  for(const auto& file:watcher->files())if(!files.contains(file))watcher->removePath(file);
  for(const auto& dir:watcher->directories())if(!dirs.contains(dir))watcher->removePath(dir);
  for(const auto& file:files)if(!watcher->files().contains(file))watcher->addPath(file);
  for(const auto& dir:dirs)if(!watcher->directories().contains(dir))watcher->addPath(dir);
 }
 QString configuredIcons(const QStringList& roots)const{
  for(const auto& dir:configDirs){
   const auto file=QDir(dir).filePath("kdeglobals");
   if(!QFileInfo(file).isReadable())continue;
   QSettings settings(file,QSettings::IniFormat);settings.sync();
   const auto name=settings.value("Icons/Theme").toString().trimmed();
   if(name.isEmpty())continue;
   return installedIconTheme(name,roots); // Invalid explicit choice shadows lower priority.
  }
  return {};
 }
 void applyIcons(bool systemFallback){
  QScopedValueRollback<bool> guard(applyingIcons,true);
  const auto before=QIcon::themeName();auto roots=QIcon::themeSearchPaths();
  for(const auto& root:QStandardPaths::locateAll(QStandardPaths::GenericDataLocation,"icons",QStandardPaths::LocateDirectory))
   if(!roots.contains(root))roots.append(root);
  if(!roots.contains("/usr/share/icons"))roots.append("/usr/share/icons");
  auto configured=configuredIcons(roots);
  // An explicit app appearance changes the effective palette even when the
  // platform owns the system palette. Match only the two installed Breeze
  // variants; native System mode and all custom themes retain authority.
  if(systemFallback||mode!=ThemeMode::System)configured=matchingIconTheme(configured,roots,qApp->palette());
  // Do not claim ownership of a native theme already equal to the user's
  // preference. Relinquishing an owned override can reset Qt's search roots;
  // restore our admitted resource/custom roots before resolving the new name.
  if(iconOverride&&configured!=lastConfiguredIcon){
   QIcon::setThemeName({});iconOverride=false;
   if(roots!=QIcon::themeSearchPaths())QIcon::setThemeSearchPaths(roots);
  }
  lastConfiguredIcon=configured;
  if(!configured.isEmpty()){
   if(roots!=QIcon::themeSearchPaths())QIcon::setThemeSearchPaths(roots);
   if(QIcon::themeName()!=configured){QIcon::setThemeName(configured);iconOverride=true;}
  }
  if(before!=QIcon::themeName())detail::refreshIconThemeButtons();
 }
 bool applyPalette(){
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
  return fallback.has_value();
 }
 void apply(){
  const bool fallback=applyPalette();
  applyIcons(fallback);paths(); // settings may be atomically replaced
  scheduleRevision();
 }
protected:
 bool eventFilter(QObject* object,QEvent* event)override{
  if(event->type()==QEvent::ThemeChange&&!applyingIcons&&!styleRefreshing&&debounce)
   debounce->start(100);
  return QObject::eventFilter(object,event);
 }

public:
 // Connect once after the application's initial style setup. The native
 // palette stays owned by Qt; only stylesheet caches are refreshed.
 void setThemeMode(ThemeMode value){
  if(mode==value)return;
  mode=value;apply();
 }
 ThemeMode themeMode()const{return mode;}
 quint64 themeRevision()const{return revision;}
 void refreshTooltips(){refreshTooltipPalette(qApp->palette(),options.tooltipPalette);}
 // Static QIcon setters do not promise a platform ThemeChange event. After
 // an app-owned explicit setter, request the same coalesced observation.
 void observeIconThemeChange(){scheduleRevision();}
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
   if(debounce&&!applyingIcons)debounce->start(100);
  });
  watcher=std::make_unique<QFileSystemWatcher>();debounce=std::make_unique<QTimer>();debounce->setSingleShot(true);
  QObject::connect(debounce.get(),&QTimer::timeout,this,[this]{apply();});
  auto changed=[this]{debounce->start(100);};
  QObject::connect(watcher.get(),&QFileSystemWatcher::fileChanged,this,changed);
  QObject::connect(watcher.get(),&QFileSystemWatcher::directoryChanged,this,changed);
  qApp->installEventFilter(this);
  apply();
  if(options.onRevision){
   observedTheme=EffectiveTheme::current();
   QObject::connect(qApp,&QGuiApplication::fontChanged,this,[this]{
    if(!styleRefreshing)debounce->start(100);
   });
  }
 }
};

} // namespace smallthingz
