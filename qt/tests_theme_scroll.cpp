// SPDX-License-Identifier: MIT
// Copyright (c) 2026 ItsMeSamey
#include <smallthingz/desktop_ui.hpp>
#include <smallthingz/thin_scroll_style.hpp>
#include <QTemporaryDir>
#include <QStyleOption>
#include <QImage>
#include <QSaveFile>
#include <QElapsedTimer>
#include <QProxyStyle>
#include <QToolTip>

#define CHECK(condition) do { if (!(condition)) qFatal("Failed: " #condition); } while (false)
class DeletingThemeButton final : public QPushButton {
public:
 QPointer<DeletingThemeButton> sibling;
 int* receipts=nullptr;
 bool armed=false;
protected:
 bool event(QEvent* event) override {
  if(armed&&event->type()==QEvent::ThemeChange){
   armed=false;++*receipts;
   if(sibling)delete sibling.data();
   delete this;
   return true;
  }
  return QPushButton::event(event);
 }
};
static void settle(int ms){QEventLoop loop;QTimer::singleShot(ms,&loop,&QEventLoop::quit);loop.exec();}
static void waitRevision(const QList<smallthingz::EffectiveThemeRevision>& seen,int count){
 QElapsedTimer elapsed;elapsed.start();
 while(seen.size()<count&&elapsed.elapsed()<3000)settle(25);
 CHECK(seen.size()==count);
 settle(250);CHECK(seen.size()==count);
}
static void verifyEffectiveThemeRevision(QApplication& app,const QTemporaryDir& fixture){
 const auto originalPalette=app.palette();const auto originalFont=app.font();
 const auto originalName=QIcon::themeName();const auto originalRoots=QIcon::themeSearchPaths();
 const auto config=fixture.filePath("kdeglobals");
 const auto iconRoot=fixture.filePath("icons");
 const QString iconName="smallthingz-revision-fixture";
 CHECK(QDir().mkpath(iconRoot+"/"+iconName));
 const auto write=[](const QString& path,const QByteArray& bytes){
  QSaveFile file(path);CHECK(file.open(QIODevice::WriteOnly));
  CHECK(file.write(bytes)==bytes.size());CHECK(file.commit());
 };
 write(iconRoot+"/"+iconName+"/index.theme","[Icon Theme]\nName=Revision Fixture\nDirectories=\n");
 QList<smallthingz::EffectiveThemeRevision> seen;
 smallthingz::DesktopThemeOptions options;
 options.stylePolicy=smallthingz::DesktopStylePolicy::Native;
 options.onRevision=[&](auto change){seen.append(change);};
 auto* nativeStyle=app.style();
 {
  smallthingz::DesktopUi ui(app,options);
  CHECK(app.style()==nativeStyle&&!dynamic_cast<smallthingz::SharpMenuStyle*>(app.style()));
  settle(250);CHECK(seen.isEmpty()&&ui.themeRevision()==0);
  auto palette=originalPalette;palette.setColor(QPalette::Window,QColor(24,35,46));app.setPalette(palette);
  palette.setColor(QPalette::Window,QColor(47,58,69));app.setPalette(palette);
  waitRevision(seen,1);
  CHECK(seen.last().revision==1&&seen.last().paletteChanged&&!seen.last().iconsChanged&&!seen.last().fontChanged);
  CHECK(app.palette().color(QPalette::Window)==QColor(47,58,69));
  app.setPalette(app.palette());ui.setThemeMode(smallthingz::ThemeMode::System);
  settle(250);CHECK(seen.size()==1&&ui.themeRevision()==1);
  auto font=originalFont;font.setPointSizeF(qMax(8.0,font.pointSizeF())+2.0);app.setFont(font);
  waitRevision(seen,2);CHECK(seen.last().revision==2&&seen.last().fontChanged&&!seen.last().iconsChanged);
  const QByteArray configured="[Icons]\nTheme="+iconName.toUtf8()+"\n";
  write(config,configured);
  waitRevision(seen,3);CHECK(seen.last().revision==3&&seen.last().iconsChanged);
  CHECK(QIcon::themeName()==iconName&&QIcon::themeSearchPaths().contains(iconRoot));
  write(config,configured);settle(350);CHECK(seen.size()==3&&ui.themeRevision()==3);
  CHECK(QFile::remove(config));
  waitRevision(seen,4);CHECK(seen.last().revision==4&&seen.last().iconsChanged);
  CHECK(QIcon::themeName()!=iconName);
  write(config,configured);
  waitRevision(seen,5);CHECK(seen.last().revision==5&&seen.last().iconsChanged&&ui.themeRevision()==5);
  CHECK(QFile::remove(config));waitRevision(seen,6);
  // Characterize real direct QIcon setter notification on this Qt build;
  // the public API does not require a platform event from a static setter.
  QIcon::setThemeName(iconName);settle(350);
  CHECK(seen.size()==6||seen.size()==7);const bool directNameObserved=seen.size()==7;
  ui.observeIconThemeChange();ui.observeIconThemeChange();waitRevision(seen,7);
  CHECK(seen.last().revision==7&&seen.last().iconsChanged&&QIcon::themeName()==iconName);
  auto roots=QIcon::themeSearchPaths();const auto custom=fixture.filePath("extra-icon-root");
  CHECK(QDir().mkpath(custom));CHECK(!roots.contains(custom));roots.append(custom);
  QIcon::setThemeSearchPaths(roots);settle(350);
  CHECK(seen.size()==7||seen.size()==8);const bool directRootsObserved=seen.size()==8;
  ui.observeIconThemeChange();waitRevision(seen,8);
  CHECK(seen.last().revision==8&&seen.last().iconsChanged&&QIcon::themeSearchPaths().contains(custom));
  ui.observeIconThemeChange();settle(250);CHECK(seen.size()==8);
  qInfo("SMALLTHINGZ_QT_DIRECT_ICON_SETTER_AUTO name=%d roots=%d",directNameObserved,directRootsObserved);
 }
 const auto count=seen.size();
 app.setPalette(originalPalette);app.setFont(originalFont);
 QIcon::setThemeName(originalName);QIcon::setThemeSearchPaths(originalRoots);
 settle(250);CHECK(seen.size()==count); // No queued delivery to a destroyed controller.
 qInfo("SMALLTHINGZ_QT_EFFECTIVE_THEME_REVISION_PASS");
}
// Late subscribers use the same effective revision without an initial callback
// or a second watcher. Deletion/replacement during dispatch must be safe.
static void verifyLateRevisionObservers(QApplication& app) {
 const auto originalPalette=app.palette();const auto originalFont=app.font();
 const auto originalName=QIcon::themeName();
 smallthingz::DesktopThemeOptions options;options.stylePolicy=smallthingz::DesktopStylePolicy::Native;
 auto ui=std::make_unique<smallthingz::DesktopUi>(app,options);
 auto setColor=[&](QColor c){auto p=app.palette();p.setColor(QPalette::Window,c);app.setPalette(p);};
 setColor(QColor(43,56,69));settle(250);CHECK(ui->themeRevision()==0);
 QObject ownerA,ownerB,ownerLater;
 QPointer<QObject> ownerC=new QObject,retiredBefore=new QObject;
 QList<smallthingz::EffectiveThemeRevision> a,b;
 int oldB=0,c=0,retired=0;
 bool replace=true;
 ui->observeRevision(ownerA,[&](auto change){
  a.append(change);
  if(replace){
   replace=false;
   // Old B was in the revision's snapshot but is no longer current.
   ui->observeRevision(ownerB,[&](auto revision){b.append(revision);});
   delete ownerC.data();
  }
 });
 ui->observeRevision(ownerB,[&](auto){++oldB;});
 ui->observeRevision(*ownerC,[&](auto){++c;});
 ui->observeRevision(*retiredBefore,[&](auto){++retired;});
 settle(250);CHECK(a.isEmpty()&&oldB==0&&c==0&&retired==0&&ui->themeRevision()==0);
 setColor(QColor(74,86,98));setColor(QColor(75,87,99));
 delete retiredBefore.data();
 waitRevision(a,1);
 CHECK(a.last().revision==1&&a.last().paletteChanged&&!a.last().fontChanged&&!a.last().iconsChanged);
 CHECK(b.isEmpty()&&oldB==0&&c==0&&retired==0&&ownerC.isNull()&&retiredBefore.isNull());
 app.setPalette(app.palette());settle(250);CHECK(a.size()==1&&b.isEmpty());
 setColor(QColor(100,111,122));waitRevision(a,2);
 CHECK(b.size()==1&&b.last().revision==a.last().revision&&b.last().paletteChanged);
 auto font=originalFont;font.setPointSizeF(qMax(8.0,font.pointSizeF())+1.0);
 app.setFont(font);waitRevision(a,3);
 CHECK(b.size()==2&&b.last().revision==a.last().revision&&b.last().fontChanged);
 QIcon::setThemeName(QStringLiteral("smallthingz-late-observer-fixture"));
 ui->observeIconThemeChange();ui->observeIconThemeChange();waitRevision(a,4);
 CHECK(b.size()==3&&b.last().revision==a.last().revision&&b.last().iconsChanged);
 // Last observer removed: no tracking or notification from idle changes.
 ui->observeRevision(ownerA,{});ui->observeRevision(ownerB,{});
 const auto last=ui->themeRevision();
 setColor(QColor(121,132,143));app.setFont(originalFont);
 ui->observeIconThemeChange();settle(350);
 CHECK(a.size()==4&&b.size()==3&&ui->themeRevision()==last);
 bool delivered=false;int later=0;
 ui->observeRevision(ownerLater,[&](auto change){
  CHECK(change.revision==last+1&&change.paletteChanged);delivered=true;
  ui.reset(); // queued dispatch must not access the destroyed controller
 });
 ui->observeRevision(ownerB,[&](auto){++later;});
 settle(250);CHECK(!delivered&&later==0);
 setColor(QColor(144,155,166));settle(400);
 CHECK(delivered&&!ui&&later==0);
 // Construction-time policy callback precedes late observers and may retire
 // one itself. Existing option callback semantics remain zero-initial.
 int legacy=0,late=0;QPointer<QObject> legacyVictim=new QObject;
 options.onRevision=[&](auto){++legacy;if(legacyVictim)delete legacyVictim.data();};
 ui=std::make_unique<smallthingz::DesktopUi>(app,options);
 ui->observeRevision(*legacyVictim,[&](auto){++late;});
 settle(250);CHECK(legacy==0&&late==0);
 setColor(QColor(167,178,189));settle(400);
 CHECK(legacy==1&&late==0&&legacyVictim.isNull());
 ui.reset();
 app.setPalette(originalPalette);app.setFont(originalFont);QIcon::setThemeName(originalName);
 settle(250);CHECK(legacy==1&&late==0);
 qInfo("SMALLTHINGZ_QT_LATE_THEME_OBSERVERS_PASS");
}
// A forced app appearance must keep configured Breeze icons readable even
// when the native platform (rather than the KDE fallback) owns System colors.
static void verifyExplicitModeIconContrast(QApplication& app,const QTemporaryDir& fixture){
 const auto originalPalette=app.palette();
 const auto originalName=QIcon::themeName();const auto originalRoots=QIcon::themeSearchPaths();
 const auto config=fixture.filePath("kdeglobals");
 const auto root=fixture.filePath("mode-icons");
 const QString actionName="smallthingz-mode-fixture-action";
 const auto write=[](const QString& path,const QByteArray& bytes){
  QSaveFile file(path);CHECK(file.open(QIODevice::WriteOnly));
  CHECK(file.write(bytes)==bytes.size());CHECK(file.commit());
 };
 const auto install=[&](const QString& name,QColor foreground){
  const auto dir=root+"/"+name;
  CHECK(QDir().mkpath(dir+"/16x16/actions"));
  write(dir+"/index.theme","[Icon Theme]\nName="+name.toUtf8()+
   "\nDirectories=16x16/actions\n[16x16/actions]\nSize=16\nContext=Actions\nType=Fixed\n");
  QImage pixel(16,16,QImage::Format_ARGB32);pixel.fill(foreground);
  CHECK(pixel.save(dir+"/16x16/actions/"+actionName+".png"));
 };
 install("breeze",Qt::black);install("breeze-dark",Qt::white);
 install("smallthingz-mode-custom",Qt::magenta);
 auto light=originalPalette;
 for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
  light.setColor(group,QPalette::Window,Qt::white);
  light.setColor(group,QPalette::WindowText,Qt::black);
 }
 app.setPalette(light);QIcon::setThemeSearchPaths({root});
 write(config,"[Icons]\nTheme=breeze\n");
 smallthingz::DesktopThemeOptions options;options.stylePolicy=smallthingz::DesktopStylePolicy::Native;
 {
  smallthingz::DesktopUi ui(app,options);
  QPushButton existing;existing.setIcon(QIcon::fromTheme(actionName));
  const auto waitTheme=[](const QString& iconName){
   QElapsedTimer elapsed;elapsed.start();
   while(QIcon::themeName()!=iconName&&elapsed.elapsed()<3000)settle(25);
   CHECK(QIcon::themeName()==iconName);
  };
  const auto check=[&](smallthingz::ThemeMode mode,const QString& iconName,QColor foreground,bool dark){
   ui.setThemeMode(mode);waitTheme(iconName);settle(150);
   CHECK((app.palette().color(QPalette::Window).lightness()<128)==dark);
   CHECK(QIcon::themeName()==iconName);
   for(const auto& icon:{QIcon::fromTheme(actionName),existing.icon()}){
    const auto pixmap=icon.pixmap(QSize(16,16));
    CHECK(!pixmap.isNull());const auto image=pixmap.toImage();
    CHECK(image.pixelColor(image.width()/2,image.height()/2)==foreground);
   }
  };
  check(smallthingz::ThemeMode::System,"breeze",Qt::black,false);
  check(smallthingz::ThemeMode::Dark,"breeze-dark",Qt::white,true);
  check(smallthingz::ThemeMode::Light,"breeze",Qt::black,false);
  check(smallthingz::ThemeMode::Dark,"breeze-dark",Qt::white,true);
  check(smallthingz::ThemeMode::System,"breeze",Qt::black,false);
  // Do not apply this appearance policy to the native System preference.
  write(config,"[Icons]\nTheme=breeze-dark\n");waitTheme("breeze-dark");
  check(smallthingz::ThemeMode::System,"breeze-dark",Qt::white,false);
  check(smallthingz::ThemeMode::Light,"breeze",Qt::black,false);
  check(smallthingz::ThemeMode::System,"breeze-dark",Qt::white,false);
  write(config,"[Icons]\nTheme=smallthingz-mode-custom\n");waitTheme("smallthingz-mode-custom");
  check(smallthingz::ThemeMode::Dark,"smallthingz-mode-custom",Qt::magenta,true);
  check(smallthingz::ThemeMode::Light,"smallthingz-mode-custom",Qt::magenta,false);
  check(smallthingz::ThemeMode::System,"smallthingz-mode-custom",Qt::magenta,false);
  CHECK(QFile::remove(config));settle(450);
 }
 app.setPalette(originalPalette);QIcon::setThemeName(originalName);QIcon::setThemeSearchPaths(originalRoots);
 settle(150);qInfo("SMALLTHINGZ_QT_EXPLICIT_MODE_ICON_CONTRAST_PASS");
}
// Reproduce the real style-identity loss: the public QProxyStyle interface
// is visible before QSS and hidden by QStyleSheetStyle afterward. The test
// uses real stock Fusion tooltip rendering and actual popup pixel grabs.
class TooltipWitnessStyle final : public QProxyStyle, public smallthingz::detail::TooltipSurface {
public:
 TooltipWitnessStyle():QProxyStyle(QStyleFactory::create("Fusion")){}
 QColor tooltipColor(const QPalette&,QPalette::ColorGroup)const override{return QColor(255,0,255);}
};
static void verifyTooltipProvider(QApplication& app){
 const auto originalPalette=app.palette(),originalTooltip=QToolTip::palette();
 app.setStyle(new TooltipWitnessStyle);
 CHECK(dynamic_cast<const smallthingz::detail::TooltipSurface*>(app.style()));
 app.setStyleSheet(QStringLiteral("QPushButton { padding: 2px; }"));
 CHECK(!dynamic_cast<const smallthingz::detail::TooltipSurface*>(app.style()));
 const auto qss=app.styleSheet();
 const auto provider=[](const QPalette& p,QPalette::ColorGroup g){
  const auto native=p.color(g,QPalette::Window);
  const auto base=native.lightness()<128?native.lighter(155):native.darker(108);
  return smallthingz::TooltipPaletteColors{base,p.color(g,QPalette::WindowText),base.darker(125)};
 };
 const auto paletteFor=[&](bool dark){
  auto p=originalPalette;
  for(auto g:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
   const int shift=g==QPalette::Disabled?8:g==QPalette::Inactive?4:0;
   p.setColor(g,QPalette::Window,dark?QColor(34+shift,36+shift,40+shift):QColor(235-shift,237-shift,240-shift));
   p.setColor(g,QPalette::WindowText,dark?QColor(235,236,238):QColor(29,31,33));
   p.setColor(g,QPalette::ToolTipBase,QColor(255,255,220));
   p.setColor(g,QPalette::ToolTipText,Qt::black);
  }return p;
 };
 app.setPalette(paletteFor(true));
 // Default consumer behavior remains two-role-only; custom resolver is opt-in.
 const auto old=QToolTip::palette();smallthingz::refreshTooltipPalette(app.palette());
 for(auto g:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
  auto p=app.palette();p.setCurrentColorGroup(g);
  const auto tip=QToolTip::palette();
  CHECK(tip.color(g,QPalette::ToolTipBase)==smallthingz::detail::surfaceColor(p,smallthingz::Surface::Chrome).toRgb());
  CHECK(tip.color(g,QPalette::ToolTipText)==p.color(g,QPalette::WindowText));
  CHECK(tip.color(g,QPalette::Window)==old.color(g,QPalette::Window));
  CHECK(tip.color(g,QPalette::Mid)==old.color(g,QPalette::Mid));
 }
 {
  smallthingz::DesktopThemeOptions options;options.stylePolicy=smallthingz::DesktopStylePolicy::Native;
  options.tooltipPalette=provider;smallthingz::DesktopUi ui(app,options);
  // Real application may install QSS after DesktopUi construction; explicit
  // one-shot observation is sufficient, later palette/font events automatic.
  app.setStyleSheet(qss+QStringLiteral(" QToolButton { margin: 1px; }"));
  ui.refreshTooltips();
  const auto currentQss=app.styleSheet();
  QPushButton anchor("Fixture");anchor.resize(220,80);anchor.show();settle(50);
  const auto check=[&]{
   const auto p=app.palette(),tip=QToolTip::palette();
   for(auto g:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
    const auto c=provider(p,g);
    CHECK(tip.color(g,QPalette::ToolTipBase)==c.base && tip.color(g,QPalette::Window)==c.base);
    CHECK(tip.color(g,QPalette::ToolTipText)==c.text && tip.color(g,QPalette::WindowText)==c.text);
    CHECK(tip.color(g,QPalette::Mid)==c.edge);
    CHECK(tip.color(g,QPalette::Highlight)==p.color(g,QPalette::Highlight));
   }
   CHECK(app.styleSheet()==currentQss&&!dynamic_cast<const smallthingz::detail::TooltipSurface*>(app.style()));
   const auto unchanged=QToolTip::palette().cacheKey();ui.refreshTooltips();ui.refreshTooltips();
   CHECK(QToolTip::palette().cacheKey()==unchanged);
   const QString label="Synthetic tooltip color witness";
   QToolTip::showText(anchor.mapToGlobal(QPoint(20,20)),label,&anchor,QRect(),2000);settle(100);
   CHECK(QToolTip::isVisible()&&QToolTip::text()==label);
   QWidget* popup=nullptr;
   for(auto* w:QApplication::topLevelWidgets())if(w->windowType()==Qt::ToolTip&&w->isVisible()){CHECK(!popup);popup=w;}
   CHECK(popup);
   const auto expected=provider(p,QPalette::Inactive);
   CHECK(popup->palette().color(QPalette::Inactive,QPalette::ToolTipBase)==expected.base);
   CHECK(popup->palette().color(QPalette::Inactive,QPalette::Mid)==expected.edge);
   // Actual stock tooltip paint must include broad provider-colored interior,
   // not the stale pale fallback or the unrelated style witness magenta.
   const auto image=popup->grab().toImage();CHECK(image.width()>8&&image.height()>8);
   int matches=0,total=0;
   for(int y=2;y<image.height()-2;++y)for(int x=2;x<image.width()-2;++x){
    const auto pixel=image.pixelColor(x,y);++total;
    if(qAbs(pixel.red()-expected.base.red())+qAbs(pixel.green()-expected.base.green())+qAbs(pixel.blue()-expected.base.blue())<=5)++matches;
   }
   CHECK(matches*3>total);
   QToolTip::hideText();settle(350);
  };
  check();
  app.setPalette(paletteFor(false));settle(350);check();
  app.setPalette(paletteFor(true));settle(350);check();
  qInfo("SMALLTHINGZ_QT_QSS_TOOLTIP_PROVIDER_PALETTE_AND_PIXELS_PASS");
 }
 app.setStyleSheet({});app.setStyle("Fusion");app.setPalette(originalPalette);QToolTip::setPalette(originalTooltip);settle(100);
}
int main(int argc,char **argv) {
 QTemporaryDir fixture;
 CHECK(fixture.isValid());
 const QByteArray isolated=QFile::encodeName(fixture.path());
 qputenv("XDG_CONFIG_HOME",isolated);
 qputenv("XDG_CONFIG_DIRS",isolated);
 qputenv("XDG_DATA_HOME",isolated);
 qputenv("XDG_DATA_DIRS",isolated);
 qputenv("XDG_CURRENT_DESKTOP","smallthingz-test");
 QApplication app(argc,argv);
 app.setStyle("Fusion");
 if(app.arguments().contains("--explicit-mode-icons-only")){verifyExplicitModeIconContrast(app,fixture);return 0;}
 if(app.arguments().contains("--late-theme-observers-only")){verifyLateRevisionObservers(app);return 0;}
 verifyTooltipProvider(app);
 if(app.arguments().contains("--tooltip-provider-only"))return 0;
 verifyEffectiveThemeRevision(app,fixture);
 verifyLateRevisionObservers(app);
 verifyExplicitModeIconContrast(app,fixture);
 smallthingz::DesktopThemeOptions options;
 options.refreshedPopupNames={QStringLiteral("frostPopup")};
 smallthingz::DesktopUi theme(app,options);
 CHECK(dynamic_cast<smallthingz::SharpMenuStyle*>(app.style()));
 app.setStyleSheet(QStringLiteral("QWidget { color: palette(window-text); }"));
 QWidget popup;popup.setObjectName("frostPopup");
 popup.setStyleSheet(QStringLiteral("background: palette(window);"));
 const auto global=app.styleSheet(),local=popup.styleSheet();
 auto palette=app.palette();palette.setColor(QPalette::Window,QColor(24,36,48));
 app.setPalette(palette);
 QCoreApplication::processEvents();
 CHECK(app.palette().color(QPalette::Window)==QColor(24,36,48));
 CHECK(app.styleSheet()==global && popup.styleSheet()==local);
 // The System base must survive explicit appearance changes, including
 // a native palette replacement while a forced mode is active.
 const auto base=app.palette();
 theme.setThemeMode(smallthingz::ThemeMode::Light);
 CHECK(app.palette().color(QPalette::Window).lightness()>=128);
 CHECK(app.palette().color(QPalette::Highlight)==base.color(QPalette::Highlight));
 auto replacement=base;replacement.setColor(QPalette::Window,QColor(40,50,60));
 app.setPalette(replacement);
 CHECK(app.palette().color(QPalette::Window).lightness()>=128);
 theme.setThemeMode(smallthingz::ThemeMode::System);
 CHECK(app.palette().color(QPalette::Window)==QColor(40,50,60));
 QCoreApplication::processEvents();
 CHECK(app.styleSheet()==global && popup.styleSheet()==local);
 CHECK(QToolTip::palette().color(QPalette::Inactive,QPalette::ToolTipText)==app.palette().color(QPalette::Inactive,QPalette::WindowText));
 // The application-selected QPA never loses authority to KDE fallback.
 qputenv("XDG_CURRENT_DESKTOP","mywm");qputenv("QT_QPA_PLATFORMTHEME","xdgdesktopportal");
 qputenv("MYWM_QT_THEME_DEFAULT","xdgdesktopportal");
 CHECK(smallthingz::SystemPalette::needsKdeFallback());
 qputenv("MYWM_QT_THEME_DEFAULT","other");
 CHECK(!smallthingz::SystemPalette::needsKdeFallback());

 // Use the production dispatch helper with real QWidget handlers. Whichever
 // button receives ThemeChange first destroys both itself and the other
 // pending recipient. No subsequent raw-pointer update/send is legal.
 int themeReceipts=0;
 QPointer<DeletingThemeButton> a=new DeletingThemeButton,b=new DeletingThemeButton;
 a->sibling=b;b->sibling=a;a->receipts=b->receipts=&themeReceipts;a->armed=b->armed=true;
 smallthingz::detail::refreshIconThemeButtons();
 CHECK(a.isNull()&&b.isNull()&&themeReceipts==1);

 // Scoped exact native scrollbar geometry: no invisible arrow hit areas,
 // correct page direction and live palette-derived paint.
 smallthingz::ThinScrollStyle style(QStyleFactory::create("Fusion"));
 const auto check=[&](Qt::Orientation axis,bool upsideDown) {
  QStyleOptionSlider s;
  s.orientation=axis;s.upsideDown=upsideDown;
  s.rect=axis==Qt::Horizontal?QRect(0,0,100,6):QRect(0,0,6,100);
  s.minimum=0;s.maximum=100;s.pageStep=25;s.sliderPosition=50;
  s.palette=palette;s.state=QStyle::State_Enabled;
  const auto thumb=style.subControlRect(QStyle::CC_ScrollBar,&s,QStyle::SC_ScrollBarSlider);
  CHECK((axis==Qt::Horizontal?thumb.width():thumb.height())==20);
  CHECK(thumb.center()==s.rect.center());
  CHECK(style.hitTestComplexControl(QStyle::CC_ScrollBar,&s,thumb.center())==QStyle::SC_ScrollBarSlider);
  CHECK(style.subControlRect(QStyle::CC_ScrollBar,&s,QStyle::SC_ScrollBarAddLine).isEmpty());
  const auto lead=s.rect.topLeft();
  CHECK(style.hitTestComplexControl(QStyle::CC_ScrollBar,&s,lead)==(upsideDown?QStyle::SC_ScrollBarAddPage:QStyle::SC_ScrollBarSubPage));
  QImage first(s.rect.size(),QImage::Format_ARGB32_Premultiplied);first.fill(Qt::transparent);
  QPainter p(&first);style.drawComplexControl(QStyle::CC_ScrollBar,&s,&p);p.end();
  CHECK(first.pixelColor(thumb.center()).alpha()>first.pixelColor(lead).alpha());
  s.palette.setColor(QPalette::WindowText,QColor(210,30,100));
  QImage second(s.rect.size(),QImage::Format_ARGB32_Premultiplied);second.fill(Qt::transparent);
  QPainter q(&second);style.drawComplexControl(QStyle::CC_ScrollBar,&s,&q);q.end();
  CHECK(first.pixelColor(thumb.center())!=second.pixelColor(thumb.center()));
  s.maximum=s.minimum;
  CHECK(style.subControlRect(QStyle::CC_ScrollBar,&s,QStyle::SC_ScrollBarSlider)==s.rect);
 };
 CHECK(style.pixelMetric(QStyle::PM_ScrollBarExtent)==6);
 CHECK(style.pixelMetric(QStyle::PM_ScrollBarSliderMin)==20);
 for(auto direction:{Qt::Horizontal,Qt::Vertical})for(bool invert:{false,true})check(direction,invert);
 qInfo("SMALLTHINGZ_QT_THEME_SCROLL_PASS");
}
