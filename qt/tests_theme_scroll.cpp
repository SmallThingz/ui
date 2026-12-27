// SPDX-License-Identifier: MIT
// Copyright (c) 2026 ItsMeSamey
#include <smallthingz/desktop_ui.hpp>
#include <smallthingz/thin_scroll_style.hpp>
#include <QTemporaryDir>
#include <QStyleOption>
#include <QImage>
#include <QSaveFile>
#include <QElapsedTimer>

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
 verifyEffectiveThemeRevision(app,fixture);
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
