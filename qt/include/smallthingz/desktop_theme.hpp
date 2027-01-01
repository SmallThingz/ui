// SPDX-License-Identifier: MIT
// Copyright (c) 2026 ItsMeSamey
// Source provenance: MyVid (MIT); see qt/licenses/MyVid-MIT.txt.
#pragma once
#include <QtWidgets>
#include <QStyleHints>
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
#ifdef SMALLTHINGZ_BREEZE_PROFILE_FIXTURE
// Standalone synthetic test only: deterministically replace an input between
// resolver read and actual watch installation. Not present in production.
inline std::function<void(QFileSystemWatcher&)> beforeBreezeWatchArm;
#endif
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
// Preserve native platform chrome unless a valid MyWM KDE fallback is
// admitted. Scope this deliberately; existing consumers keep Shared.
enum class DesktopSystemChromePolicy { Shared, KdeFallbackOnly };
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
 DesktopSystemChromePolicy systemChromePolicy=DesktopSystemChromePolicy::Shared;
 // Owned consumers opt into exact platform role surfaces and controls.
 bool nativePaletteRoles=false;
};

// Qt's configured platform theme owns the live application palette.
// An installed, explicitly configured KDE icon theme takes precedence over
// GTK's Wayland fallback icon name. Only a standalone session may read KDE
// palette roles; never install an application-specific light/dark palette.
class DesktopTheme final : public QObject {
 std::unique_ptr<QFileSystemWatcher> watcher;
 std::unique_ptr<QTimer> debounce;
 QStringList configDirs,roleWatchFiles;
 QList<QPair<QString,SystemPalette::InputStamp>> roleInputSnapshot;
 DesktopThemeOptions options;
 QString path,lastConfiguredIcon;
 std::optional<QPalette> fallbackNativeTooltip;
 std::optional<QString> fallbackNativeIcons;
 bool effectiveKdeFallback=false;
 bool kdeFallbackOnly()const{return options.systemChromePolicy==DesktopSystemChromePolicy::KdeFallbackOnly;}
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
 struct RevisionObserver {
  QObject* owner;
  QPointer<QObject> lifetime;
  quint64 serial;
  std::function<void(EffectiveThemeRevision)> callback;
  QMetaObject::Connection retirement;
 };
 QList<RevisionObserver> observers;
 quint64 observerSerial=0;
 QMetaObject::Connection revisionFontConnection;
 void startRevisionObservation(){
  if(observedTheme)return;
  observedTheme=EffectiveTheme::current();
  revisionFontConnection=QObject::connect(qApp,&QGuiApplication::fontChanged,this,[this]{
   if(!styleRefreshing)debounce->start(100);
  });
 }
 auto findObserver(QObject* owner){
  return std::find_if(observers.begin(),observers.end(),[owner](const auto& entry){return entry.owner==owner;});
 }
 void removeObserver(QObject* owner){
  auto entry=findObserver(owner);
  if(entry==observers.end())return;
  // Retire storage before destroying a closure that may own other QObjects.
  auto retired=std::move(entry->callback);
  QObject::disconnect(entry->retirement);
  observers.erase(entry);
  if(observers.isEmpty()&&!options.onRevision){
   QObject::disconnect(revisionFontConnection);revisionFontConnection={};
   observedTheme.reset();
  }
 }
 void scheduleRevision(){
  if(!observedTheme||revisionQueued)return;
  revisionQueued=true;
  QTimer::singleShot(0,this,[this]{
   revisionQueued=false;
   if(!observedTheme)return; // The last late owner may have retired.
   const auto current=EffectiveTheme::current();
   EffectiveThemeRevision change{revision+1,current.palette!=observedTheme->palette,
    !current.sameIcons(*observedTheme),current.font!=observedTheme->font};
   if(!change.paletteChanged&&!change.iconsChanged&&!change.fontChanged)return;
   observedTheme=current;revision=change.revision;
   // Snapshot identities before dispatch. Each callback can destroy itself,
   // another owner, replace another subscription, or destroy DesktopUi.
   QList<QPair<QObject*,quint64>> targets;
   for(const auto& entry:std::as_const(observers))targets.append({entry.owner,entry.serial});
   const QPointer<DesktopTheme> live(this);
   auto callback=options.onRevision;
   if(callback)callback(change);
   if(!live)return;
   for(const auto& target:std::as_const(targets)){
    const auto entry=findObserver(target.first);
    if(entry==observers.end()||entry->serial!=target.second||!entry->lifetime)continue;
    auto callback=entry->callback;callback(change);
    if(!live)return;
   }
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
   if(options.tooltipPalette||kdeFallbackOnly())refreshTooltips();
   stylePalette=qApp->palette();styleFont=qApp->font();styleRefreshing=false;
  });
 }
 // Watch the exact file once it exists. If absent, watch its nearest
 // existing parent until creation (including a missing config directory).
 // Atomic replacement removes a Qt file watch, so rearm after each refresh.
 void paths(){
  QStringList files,dirs;
  const auto directories=kdeFallbackOnly()
   ?(SystemPalette::needsKdeFallback()&&!path.isEmpty()?QStringList{QFileInfo(path).absolutePath()}:QStringList{})
   :configDirs;
  auto watched=roleWatchFiles;
  for(const auto& dir:directories)watched<<QDir(dir).filePath("kdeglobals");
  watched.removeDuplicates();
  for(const auto& file:watched){
   const auto dir=QFileInfo(file).absolutePath();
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
  if(kdeFallbackOnly()){
   QString configured;
   if(systemFallback&&!path.isEmpty()){
    QSettings settings(path,QSettings::IniFormat);settings.sync();
    configured=installedIconTheme(settings.value("Icons/Theme").toString().trimmed(),roots);
   }
   // Only own the literal configured icon name during an admitted fallback.
   // Preserve the exact native theme name when it is relinquished.
   if(!configured.isEmpty()){
    if(!fallbackNativeIcons)fallbackNativeIcons=before;
    if(configured!=before)QIcon::setThemeName(configured);
   }else if(fallbackNativeIcons){
    if(*fallbackNativeIcons!=before)QIcon::setThemeName(*fallbackNativeIcons);
    fallbackNativeIcons.reset();
   }
   if(before!=QIcon::themeName())detail::refreshIconThemeButtons();
   return;
  }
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
  // Owned native-role consumers defer to the actual Qt platform palette
  // except for the explicitly admitted MyWM fallback. Preserve the old
  // broader standalone fallback only for legacy non-opt-in consumers.
  const bool admitted=(options.nativePaletteRoles||kdeFallbackOnly())?SystemPalette::needsKdeFallback():paletteFallback;
  std::optional<QPalette> fallback;
  roleWatchFiles.clear();roleInputSnapshot.clear();
  if(admitted&&options.nativePaletteRoles){
   auto resolved=SystemPalette::readInstalled(path,native);
   fallback=std::move(resolved.palette);roleWatchFiles=std::move(resolved.paths);roleInputSnapshot=std::move(resolved.observed);
  }else if(admitted)fallback=SystemPalette::read(path,native);
  effectiveKdeFallback=fallback.has_value();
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
  applyIcons(fallback);
#ifdef SMALLTHINGZ_BREEZE_PROFILE_FIXTURE
  if(!roleInputSnapshot.isEmpty()&&detail::beforeBreezeWatchArm){
   auto hook=std::move(detail::beforeBreezeWatchArm);detail::beforeBreezeWatchArm={};hook(*watcher);
  }
#endif
  paths(); // settings may be atomically replaced
  // The read→watch-arm gap is not covered by file events. Revalidate the
  // exact pre-read identities after successful/attempted watch installation;
  // only changed inputs request the existing coalesced event retry.
  if(std::any_of(roleInputSnapshot.cbegin(),roleInputSnapshot.cend(),[](const auto& entry){
   return SystemPalette::inputStamp(entry.first)!=entry.second;
  }))debounce->start(100);
  if(kdeFallbackOnly())refreshTooltips(); // admission can change without a palette signal
  scheduleRevision();
 }
protected:
 bool eventFilter(QObject* object,QEvent* event)override{
  if(object==qApp){
   const bool palette=event->type()==QEvent::ApplicationPaletteChange;
   // A palette we applied must never become the next native base.
   if(palette&&!applying&&!styleRefreshing){
    native=qApp->palette();
    applyPalette();
    if(debounce&&!applyingIcons)debounce->start(100);
   }
   if(styleTracked&&(palette||event->type()==QEvent::ApplicationFontChange))scheduleStyles();
  }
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
 // Late widget owners share the existing coalesced effective revision.
 // One callback per owner, empty callback unregisters, no initial delivery.
 // UI-thread only; a replacement during dispatch starts with the next revision.
 void observeRevision(QObject& owner,std::function<void(EffectiveThemeRevision)> callback){
  Q_ASSERT(owner.thread()==thread());
  if(!callback){removeObserver(&owner);return;}
  startRevisionObservation();
  auto entry=findObserver(&owner);
  if(entry!=observers.end()){
   auto retired=std::move(entry->callback);
   entry->serial=++observerSerial;
   entry->callback=std::move(callback);
   return;
  }
  const auto retirement=QObject::connect(&owner,&QObject::destroyed,this,[this,key=&owner]{removeObserver(key);});
  observers.append({&owner,QPointer<QObject>(&owner),++observerSerial,std::move(callback),retirement});
 }
 void refreshTooltips(){
  // Opted-in apps always use their effective native role resolver, even
  // when native platform ownership bypasses the KDE fallback.
  if(options.nativePaletteRoles||!kdeFallbackOnly()){refreshTooltipPalette(qApp->palette(),options.tooltipPalette);return;}
  if(effectiveKdeFallback){
   if(!fallbackNativeTooltip)fallbackNativeTooltip=QToolTip::palette();
   const auto palette=qApp->palette();
   if(QToolTip::palette()!=palette)QToolTip::setPalette(palette);
  }else if(fallbackNativeTooltip){
   if(QToolTip::palette()!=*fallbackNativeTooltip)QToolTip::setPalette(*fallbackNativeTooltip);
   fallbackNativeTooltip.reset();
  }
 }
 // Static QIcon setters do not promise a platform ThemeChange event. After
 // an app-owned explicit setter, request the same coalesced observation.
 void observeIconThemeChange(){scheduleRevision();}
 // Native-role consumers need current palette roles in this event turn.
 // The existing delayed platform/file refresh remains responsible for
 // config/icon ownership; exact effective duplicate revisions are ignored.
 void observeNativePaletteChange(){
  if(!options.nativePaletteRoles)return;
  scheduleStyles();
  scheduleRevision();
 }

 void trackStyles(){
  if(styleTracked)return;
  styleTracked=true;
  stylePalette=qApp->palette();styleFont=qApp->font();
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
  watcher=std::make_unique<QFileSystemWatcher>();debounce=std::make_unique<QTimer>();debounce->setSingleShot(true);
  QObject::connect(debounce.get(),&QTimer::timeout,this,[this]{apply();});
  auto changed=[this]{debounce->start(100);};
  QObject::connect(watcher.get(),&QFileSystemWatcher::fileChanged,this,changed);
  QObject::connect(watcher.get(),&QFileSystemWatcher::directoryChanged,this,changed);
#if QT_VERSION >= QT_VERSION_CHECK(6,5,0)
  if(kdeFallbackOnly())QObject::connect(qApp->styleHints(),&QStyleHints::colorSchemeChanged,this,
   [changed]{changed();});
#endif
  qApp->installEventFilter(this);
  apply();
  if(options.onRevision)startRevisionObservation();
 }
 ~DesktopTheme()override{
  // Observer closure destruction may retire other owners. Disconnect before
  // member teardown, rather than relying on QObject's later base destructor.
  for(const auto& entry:std::as_const(observers))QObject::disconnect(entry.retirement);
  QObject::disconnect(revisionFontConnection);
 }
};

} // namespace smallthingz
