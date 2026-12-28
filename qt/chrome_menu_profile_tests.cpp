#include <smallthingz/chrome.hpp>
#include <QApplication>
#include <QImage>
#include <QKeyEvent>
#include <QMouseEvent>
#include <QPointer>
#include <QScreen>
#include <cstdio>
#include <cstdlib>

using smallthingz::ChromeMenu;
using smallthingz::ChromeTone;
#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr,"Failed line %d: %s\n", __LINE__, #expr); std::abort(); } } while(false)
static void settle(){for(int i=0;i<5;++i)QApplication::processEvents();}

static QPalette fixturePalette(bool light)
{
    auto p=QApplication::palette();
    for(auto g:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
        const int delta=20*int(g);
        p.setColor(g,QPalette::Window,light?QColor(220-delta,212,205,141):QColor(20+delta,40,60,141));
        p.setColor(g,QPalette::WindowText,light?QColor(12,35,53,225):QColor(220,240-delta,160,225));
        p.setColor(g,QPalette::Mid,QColor(110,112,114));
        p.setColor(g,QPalette::Highlight,light?QColor(160,64,175):QColor(32,113,185));
        p.setColor(g,QPalette::HighlightedText,Qt::white);
    }
    return p;
}
static QColor expected(const QPalette &p,QPalette::ColorGroup g,ChromeTone tone)
{
    const auto base=p.color(g,QPalette::Window),ink=p.color(g,QPalette::WindowText);
    // Native opaque 8-bit profile must preserve the original Term integer
    // blend, while the default palette profile intentionally retains alpha.
    if(tone==ChromeTone::OpaqueRgb8){
        auto channel=[](int b,int f){return (94*b+6*f+50)/100;};
        return QColor(channel(base.red(),ink.red()),channel(base.green(),ink.green()),channel(base.blue(),ink.blue()));
    }
    return QColor::fromRgbF(base.redF()+.06f*(ink.redF()-base.redF()),
                            base.greenF()+.06f*(ink.greenF()-base.greenF()),
                            base.blueF()+.06f*(ink.blueF()-base.blueF()),base.alphaF()).toRgb();
}
static void majority(const QImage &image,QRect row,QColor expectedColor)
{
    const qreal dpr=image.devicePixelRatio();
    const QRect area(QPoint(qCeil((row.left()+1)*dpr),qCeil((row.top()+1)*dpr)),
                     QPoint(qFloor(row.right()*dpr)-1,qFloor(row.bottom()*dpr)-1));
    CHECK(!area.isEmpty()&&image.rect().contains(area));
    int matched=0,total=0;
    for(int y=area.top();y<=area.bottom();++y)for(int x=area.left();x<=area.right();++x){
        ++total;matched+=image.pixelColor(x,y).rgb()==expectedColor.rgb();
    }
    CHECK(matched>total/2);
}
static void click(QMenu &menu,QPoint point)
{
    QMouseEvent press(QEvent::MouseButtonPress,point,menu.mapToGlobal(point),Qt::LeftButton,Qt::LeftButton,Qt::NoModifier);
    QMouseEvent release(QEvent::MouseButtonRelease,point,menu.mapToGlobal(point),Qt::LeftButton,Qt::NoButton,Qt::NoModifier);
    QApplication::sendEvent(&menu,&press);QApplication::sendEvent(&menu,&release);settle();
}
static void verify(ChromeTone tone,Qt::LayoutDirection direction)
{
    QWidget owner;owner.resize(600,400);owner.show();settle();
    // The legacy one-argument constructor remains the default path.
    auto *menu=tone==ChromeTone::Palette?new ChromeMenu(&owner):new ChromeMenu(&owner,tone);
    menu->setLayoutDirection(direction);
    QPixmap glyph(16,16);glyph.fill(Qt::white);
    auto *open=menu->addAction(QIcon(glyph),"Open");
    open->setShortcut(QKeySequence("Ctrl+O"));open->setShortcutVisibleInContextMenu(true);
    auto *disabled=menu->addAction(QIcon(glyph),"Disabled");disabled->setEnabled(false);
    menu->addSeparator();
    auto *tail=menu->addAction("Tail");tail->setShortcut(QKeySequence("Ctrl+T"));tail->setShortcutVisibleInContextMenu(false);
    menu->addMenu("Submenu")->addAction("Child");
    int opened=0,ignored=0,finished=0;
    QObject::connect(open,&QAction::triggered,&owner,[&]{++opened;});
    QObject::connect(disabled,&QAction::triggered,&owner,[&]{++ignored;});
    QObject::connect(tail,&QAction::triggered,&owner,[&]{++finished;});
    const QPoint popup=owner.mapToGlobal(QPoint(30,30));
    menu->popup(popup);settle();
    const QRect initial=menu->actionGeometry(open);
    for(bool light:{false,true,false}){
        const auto p=fixturePalette(light);
        QApplication::setPalette(p);settle();CHECK(!menu->chromeRefreshPending());
        for(auto g:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
            const auto color=expected(p,g,tone);
            CHECK(smallthingz::chromeSurface(p,g,tone)==color);
            if(tone==ChromeTone::Palette)CHECK(smallthingz::chromeSurface(p,g)==color);
            // QSS can resolve the actual popup's active group to an opaque brush.
            // Verify the raw role resolver separately from the visible raster.
            CHECK(smallthingz::contextMenuPalette(tone).color(g,QPalette::Window)==color);
        }
        CHECK(menu->actionGeometry(open)==initial);
        const auto g=menu->isActiveWindow()?QPalette::Active:QPalette::Inactive;
        menu->setActiveAction(nullptr);menu->repaint();settle();
        majority(menu->grab().toImage(),menu->actionGeometry(open),expected(p,g,tone));
        majority(menu->grab().toImage(),menu->actionGeometry(disabled),expected(p,g,tone));
        menu->setActiveAction(open);menu->repaint();settle();
        majority(menu->grab().toImage(),menu->actionGeometry(open),p.color(g,QPalette::Highlight));
    }
    for(auto *a:{open,disabled,tail})CHECK(menu->actionAt(menu->actionGeometry(a).center())==a);
    click(*menu,menu->actionGeometry(disabled).center());CHECK(ignored==0&&opened==0);
    if(!menu->isVisible())menu->popup(popup);
    settle();click(*menu,menu->actionGeometry(open).center());CHECK(opened==1&&ignored==0);
    menu->popup(popup);settle();menu->setActiveAction(tail);
    QKeyEvent enter(QEvent::KeyPress,Qt::Key_Return,Qt::NoModifier);
    QApplication::sendEvent(menu,&enter);settle();CHECK(finished==1&&opened==1);
    menu->popup(popup);settle();
    QPointer<QMenu> guard(menu);QApplication::setPalette(fixturePalette(true));
    delete menu;settle();CHECK(guard.isNull());
}
int main(int argc,char **argv)
{
    QApplication app(argc,argv);app.setStyle("Fusion");
    const auto original=app.palette();
    for(auto tone:{ChromeTone::Palette,ChromeTone::OpaqueRgb8})
        for(auto direction:{Qt::LeftToRight,Qt::RightToLeft}){
            QApplication::setPalette(original);verify(tone,direction);
        }
    std::fprintf(stderr,"CHROME_MENU_PROFILE_PASS scale %.1f\n",double(app.primaryScreen()->devicePixelRatio()));
}
