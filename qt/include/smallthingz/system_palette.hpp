// Derived from myted (MIT). See LICENSE-myted.
#pragma once
#include <QApplication>
#include <QColor>
#include <QDir>
#include <QFileInfo>
#include <QPalette>
#include <QSettings>
#include <QStandardPaths>
#include <QStringList>
#include <optional>
#include <memory>
#include <QFile>
#if defined(Q_OS_LINUX) && defined(SMALLTHINGZ_NATIVE_KCONFIG)
#include <KConfig>
#include <KConfigGroup>
#include <fcntl.h>
#include <unistd.h>
#endif
#include <algorithm>
#include <array>
#include <QDateTime>
#if defined(Q_OS_LINUX)
#include <sys/stat.h>
#include <cerrno>
#endif

// Generic Qt under MyWM has no KDE platform-theme plugin. Respect explicit
// KDE system colors there, but never override an explicitly selected QPA
// theme (or a different desktop's native platform theme).
namespace smallthingz::SystemPalette {
inline bool needsKdeFallback(){
 const auto qpa=qEnvironmentVariable("QT_QPA_PLATFORMTHEME");
 // The owned session portal adapter provides an appearance preference,
 // not the user's actual KDE palette roles. Other explicit QPA choices
 // continue to own their native palette.
 const bool managedPortal=qpa=="xdgdesktopportal"&&qEnvironmentVariable("MYWM_QT_THEME_DEFAULT")==qpa;
 return (qpa.isEmpty()||managedPortal) &&
        qEnvironmentVariable("XDG_CURRENT_DESKTOP").split(':').contains("mywm",Qt::CaseInsensitive);
}
inline QColor colorKey(const QSettings&settings,const QString&key){
 auto parts=settings.value(key).toStringList();
 if(parts.size()==1)parts=parts.first().split(',');
 if(parts.size()!=3)return {};
 int rgb[3];
 for(int i=0;i<3;++i){bool ok;rgb[i]=parts[i].trimmed().toInt(&ok);if(!ok||rgb[i]<0||rgb[i]>255)return {};}
 return QColor(rgb[0],rgb[1],rgb[2]);
}
inline QColor color(const QSettings&settings,const QString&section,const QString&key){
 return colorKey(settings,"Colors:"+section+'/'+key);
}
inline QColor mix(QColor a,QColor b,qreal t){
 return QColor::fromRgbF(a.redF()*(1-t)+b.redF()*t,a.greenF()*(1-t)+b.greenF()*t,a.blueF()*(1-t)+b.blueF()*t);
}
template<class Get>
inline std::optional<QPalette> fromRoles(const QPalette&base,Get get,QColor generalAccent={}){
 const auto window=get("Window","BackgroundNormal"),windowText=get("Window","ForegroundNormal"),
  view=get("View","BackgroundNormal"),text=get("View","ForegroundNormal"),
  button=get("Button","BackgroundNormal"),buttonText=get("Button","ForegroundNormal"),
  selection=get("Selection","BackgroundNormal"),selectedText=get("Selection","ForegroundNormal");
 // Do not mix a partial/invalid scheme into a native palette.
 for(auto c:{window,windowText,view,text,button,buttonText,selection,selectedText})if(!c.isValid())return {};
 const auto orColor=[](QColor a,QColor b){return a.isValid()?a:b;};
 const auto alternate=orColor(get("View","BackgroundAlternate"),::smallthingz::SystemPalette::mix(view,text,.04)),
  windowDisabled=orColor(get("Window","ForegroundInactive"),::smallthingz::SystemPalette::mix(window,windowText,.55)),
  textDisabled=orColor(get("View","ForegroundInactive"),::smallthingz::SystemPalette::mix(view,text,.55)),
  buttonDisabled=orColor(get("Button","ForegroundInactive"),::smallthingz::SystemPalette::mix(button,buttonText,.55)),
  selectionDisabled=orColor(get("Selection","ForegroundInactive"),::smallthingz::SystemPalette::mix(selection,selectedText,.55)),
  tooltip=orColor(get("Tooltip","BackgroundNormal"),window),
  tooltipText=orColor(get("Tooltip","ForegroundNormal"),windowText),
  link=orColor(get("View","ForegroundLink"),selection),
  visited=orColor(get("View","ForegroundVisited"),link);
 QPalette p=base;
 for(auto g:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
  const bool disabled=g==QPalette::Disabled;
  const auto set=[&](QPalette::ColorRole role,QColor c){p.setColor(g,role,c);};
  set(QPalette::Window,window);set(QPalette::WindowText,disabled?windowDisabled:windowText);
  set(QPalette::Base,view);set(QPalette::AlternateBase,alternate);set(QPalette::Text,disabled?textDisabled:text);
  set(QPalette::Button,button);set(QPalette::ButtonText,disabled?buttonDisabled:buttonText);
  set(QPalette::Highlight,generalAccent.isValid()?generalAccent:selection);set(QPalette::HighlightedText,disabled?selectionDisabled:selectedText);
  set(QPalette::PlaceholderText,textDisabled);set(QPalette::ToolTipBase,tooltip);set(QPalette::ToolTipText,tooltipText);
  set(QPalette::Link,link);set(QPalette::LinkVisited,visited);
  // Bevel/edge roles have no direct entries in kdeglobals; derive from
  // the actual background/foreground rather than leave light style defaults.
  set(QPalette::Light,::smallthingz::SystemPalette::mix(button,buttonText,.25));set(QPalette::Midlight,::smallthingz::SystemPalette::mix(button,buttonText,.12));
  set(QPalette::Mid,::smallthingz::SystemPalette::mix(window,windowText,.20));set(QPalette::Dark,::smallthingz::SystemPalette::mix(window,view,.6));
  set(QPalette::Shadow,::smallthingz::SystemPalette::mix(window,view,.9));set(QPalette::BrightText,windowText);
#if QT_VERSION >= QT_VERSION_CHECK(6,6,0)
  set(QPalette::Accent,generalAccent.isValid()?generalAccent:selection);
#endif
 }
 return p;
}
// Existing default consumers retain the old complete-kdeglobals-only policy.
inline std::optional<QPalette> read(const QString&path,const QPalette&base){
 if(!QFileInfo(path).isFile())return {};
 QSettings s(path,QSettings::IniFormat);s.sync();
 const auto get=[&](const char*section,const char*key){return color(s,QString::fromLatin1(section),QString::fromLatin1(key));};
 auto palette=fromRoles(base,get);
 return s.status()==QSettings::NoError?palette:std::optional<QPalette>{};
}
// MyWM fallback only: same precedence as the compositor's owned desktop
// configuration, not a new application-specific theme. The returned paths
// let the one existing DesktopTheme watcher follow only relevant inputs.
// Capture before each input read, including absent higher-priority paths.
 // Linux uses exact inode and change/write nanoseconds: same-size atomic
 // replacement or an in-place edit with restored mtime cannot look unchanged.
 using InputStamp=std::array<qint64,10>;
 inline InputStamp inputStamp(const QString& path){
#if defined(Q_OS_LINUX)
  struct stat st{};
  if(::stat(QFile::encodeName(path).constData(),&st)!=0)return {0,errno};
  return {1,qint64(st.st_dev),qint64(st.st_ino),qint64(st.st_mode),qint64(st.st_size),
   qint64(st.st_mtim.tv_sec),qint64(st.st_mtim.tv_nsec),qint64(st.st_ctim.tv_sec),qint64(st.st_ctim.tv_nsec),qint64(st.st_nlink)};
#else
  const QFileInfo f(path);
  return {qint64(f.exists()),qint64(f.isFile()),f.size(),f.lastModified().toMSecsSinceEpoch(),
   f.metadataChangeTime().toMSecsSinceEpoch(),f.birthTime().toMSecsSinceEpoch()};
#endif
 }
 struct Resolved {
  std::optional<QPalette> palette;QStringList paths;
  QList<QPair<QString,InputStamp>> observed;
  void remember(const QString& path){
   if(paths.contains(path))return;
   paths.append(path);observed.append({path,inputStamp(path)});
  }
 };
inline std::unique_ptr<QSettings> boundedIni(const QString &path){
 const QFileInfo file(path);
 if(!file.isFile()||file.size()<=0||file.size()>1024*1024)return {};
 auto result=std::make_unique<QSettings>(path,QSettings::IniFormat);
 result->sync();if(result->status()!=QSettings::NoError)return {};
 return result;
}
#if defined(Q_OS_LINUX) && defined(SMALLTHINGZ_NATIVE_KCONFIG)
// Native KDE data is not generic INI: nested groups trigger QSettings lazy
// FormatError even though these are valid installed Breeze schemes. Use the
// maintained system KConfig read-only device backend; legacy and GTK stay Qt.
struct KdeInput {
 InputStamp stamp;std::shared_ptr<QFile> file;std::unique_ptr<KConfig> config;
 bool current() const {
  struct stat st{};
  if(::fstat(file->handle(),&st)!=0)return false;
  const InputStamp fd{1,qint64(st.st_dev),qint64(st.st_ino),qint64(st.st_mode),qint64(st.st_size),
   qint64(st.st_mtim.tv_sec),qint64(st.st_mtim.tv_nsec),qint64(st.st_ctim.tv_sec),qint64(st.st_ctim.tv_nsec),qint64(st.st_nlink)};
  return fd==stamp&&(!config||!config->isDirty());
 }
};
inline std::unique_ptr<KdeInput> boundedKde(const QString& path,const InputStamp& stamp){
 if(!stamp[0]||!S_ISREG(mode_t(stamp[3]))||stamp[4]<=0||stamp[4]>1024*1024)return {};
 const int fd=::open(QFile::encodeName(path).constData(),O_RDONLY|O_NONBLOCK|O_CLOEXEC);
 if(fd<0)return {};
 auto f=std::make_shared<QFile>(path);
 if(!f->open(fd,QIODevice::ReadOnly,QFileDevice::AutoCloseHandle)){::close(fd);return {};}
 auto input=std::make_unique<KdeInput>(KdeInput{stamp,f,{}});
 if(!input->current())return {};
 input->config=std::make_unique<KConfig>(f,KConfig::SimpleConfig);
 return input;
}
inline bool absentKde(const InputStamp& stamp){
 return !stamp[0]&&(stamp[1]==ENOENT||stamp[1]==ENOTDIR);
}
inline QColor kdeColor(const KConfigGroup& g,const QString& key){
 auto parts=g.readEntry(key,QStringList{});
 if(parts.size()==1)parts=parts.first().split(',');
 if(parts.size()!=3)return {};
 int rgb[3];
 for(int i=0;i<3;++i){bool ok=false;rgb[i]=parts[i].trimmed().toInt(&ok);if(!ok||rgb[i]<0||rgb[i]>255)return {};}
 return QColor(rgb[0],rgb[1],rgb[2]);
}
inline Resolved readInstalled(const QString&path,const QPalette&base){
 Resolved result;
 if(path.isEmpty())return result;
 result.remember(path);
 const auto config=QFileInfo(path).absolutePath();
 const auto gtk4=QDir(config).filePath("gtk-4.0/settings.ini");
 const auto gtk3=QDir(config).filePath("gtk-3.0/settings.ini");
 result.remember(gtk4);result.remember(gtk3);
 auto kde=boundedKde(path,result.observed.first().second);
 if(!kde&&!absentKde(result.observed.first().second))return result;
 // Actual KDE General group; never arbitrary scheme paths or commands.
 const auto general=[&](const QString&key){return kde?KConfigGroup(kde->config.get(),QStringLiteral("General")).readEntry(key,QString{}).trimmed():QString{};};
 auto name=general("ColorScheme");
 if(name.isEmpty()||name.size()>128||std::any_of(name.begin(),name.end(),[](QChar c){return !(c.isLetterOrNumber()||c=='_'||c=='-'||c==' ');})){
  auto gtk=boundedIni(gtk4);if(!gtk)gtk=boundedIni(gtk3);
  const auto prefer=gtk?gtk->value("Settings/gtk-application-prefer-dark-theme").toString():QString{};
  const auto gtkName=gtk?gtk->value("Settings/gtk-theme-name").toString():QString{};
  const bool dark=prefer=="1"||prefer.compare("true",Qt::CaseInsensitive)==0||gtkName.contains("dark",Qt::CaseInsensitive);
  name=dark?QStringLiteral("BreezeDark"):QStringLiteral("BreezeLight");
 }
 std::unique_ptr<KdeInput> scheme;
 for(const auto& root:QStandardPaths::standardLocations(QStandardPaths::GenericDataLocation)){
  const auto candidate=QDir(root).filePath("color-schemes/"+name+".colors");
  if(result.paths.contains(candidate))continue;
  result.remember(candidate);
  const auto stamp=result.observed.last().second;
  scheme=boundedKde(candidate,stamp);if(scheme)break;
  if(!absentKde(stamp))return result;
 }
 bool malformedRequired=false;
 const auto get=[&](const char*section,const char*key){
  const auto group=QString::fromLatin1(section),role=QString::fromLatin1(key);
  const bool required=role=="BackgroundNormal"||role=="ForegroundNormal";
  if(kde){
   const KConfigGroup g(kde->config.get(),QStringLiteral("Colors:")+group);
   if(g.hasKey(role)){
    const auto direct=kdeColor(g,role);
    if(direct.isValid())return direct;
    if(required && group!="Tooltip"){malformedRequired=true;return QColor{};}
   }
  }
  return scheme?kdeColor(KConfigGroup(scheme->config.get(),QStringLiteral("Colors:")+group),role):QColor{};
 };
 const auto accent=kde?kdeColor(KConfigGroup(kde->config.get(),QStringLiteral("General")),QStringLiteral("AccentColor")):QColor{};
 result.palette=fromRoles(base,get,accent);
 if(malformedRequired||(kde&&!kde->current())||(scheme&&!scheme->current())||
    std::any_of(result.observed.cbegin(),result.observed.cend(),[](const auto& entry){
     return inputStamp(entry.first)!=entry.second;
    }))result.palette.reset();
 return result;
}
#elif defined(Q_OS_LINUX)
// Temporary rollout gate: existing legacy header-only consumers retain their
// old read() path. A native opt-in MUST use the exported dependency metadata.
inline Resolved readInstalled(const QString&path,const QPalette&){
 static const bool warned=[] {qWarning("Native KDE palette requires SMALLTHINGZ_NATIVE_KCONFIG system backend");return true;}();
 Q_UNUSED(warned);
 Resolved result;if(!path.isEmpty())result.remember(path);return result;
}
#else
inline Resolved readInstalled(const QString&path,const QPalette&base){
 Resolved result;
 if(path.isEmpty())return result;
 result.remember(path);
 const auto config=QFileInfo(path).absolutePath();
 const auto gtk4=QDir(config).filePath("gtk-4.0/settings.ini");
 const auto gtk3=QDir(config).filePath("gtk-3.0/settings.ini");
 result.remember(gtk4);result.remember(gtk3);
 auto kde=boundedIni(path);auto gtk=boundedIni(gtk4);if(!gtk)gtk=boundedIni(gtk3);
 // Qt INI treats the literal [General] group as root-level keys. No
 // arbitrary paths or commands: only a bounded color scheme basename.
 const auto general=[&](const QString&key){return kde?kde->value(key).toString().trimmed():QString{};};
 auto name=general("ColorScheme");
 if(name.isEmpty()||name.size()>128||std::any_of(name.begin(),name.end(),[](QChar c){return !(c.isLetterOrNumber()||c=='_'||c=='-'||c==' ');})){
  const auto prefer=gtk?gtk->value("Settings/gtk-application-prefer-dark-theme").toString():QString{};
  const auto gtkName=gtk?gtk->value("Settings/gtk-theme-name").toString():QString{};
  const bool dark=prefer=="1"||prefer.compare("true",Qt::CaseInsensitive)==0||gtkName.contains("dark",Qt::CaseInsensitive);
  name=dark?QStringLiteral("BreezeDark"):QStringLiteral("BreezeLight");
 }
 std::unique_ptr<QSettings> scheme;
 for(const auto& root:QStandardPaths::standardLocations(QStandardPaths::GenericDataLocation)){
  const auto candidate=QDir(root).filePath("color-schemes/"+name+".colors");
  result.remember(candidate);
  scheme=boundedIni(candidate);if(scheme)break;
 }
 const auto get=[&](const char*section,const char*key){
  const auto group=QString::fromLatin1(section),role=QString::fromLatin1(key);
  const auto direct=kde?color(*kde,group,role):QColor{};
  return direct.isValid()?direct:scheme?color(*scheme,group,role):QColor{};
 };
 const auto accent=kde?colorKey(*kde,"AccentColor"):QColor{};
 result.palette=fromRoles(base,get,accent);
 if((kde&&kde->status()!=QSettings::NoError)||(scheme&&scheme->status()!=QSettings::NoError))result.palette.reset();
 return result;
}
#endif
inline bool apply(){
 if(!needsKdeFallback())return false;
 static std::optional<QPalette> native;
 auto path=QDir(QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation)).filePath("kdeglobals");
 auto p=read(path,native.value_or(qApp->palette()));
 if(!p){
  // A removed or invalid config relinquishes the fallback immediately.
  if(native){const auto original=*native;native.reset();if(qApp->palette()!=original)qApp->setPalette(original);}
  return false;
 }
 if(!native)native=qApp->palette();
 if(qApp->palette()!=*p)qApp->setPalette(*p);
 return true;
}
} // namespace smallthingz::SystemPalette
