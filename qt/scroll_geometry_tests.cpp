// SPDX-License-Identifier: MIT
// Copyright (c) 2026 ItsMeSamey
#include <QtWidgets>
#include <smallthingz/scroll_style.hpp>
#include "../native/applications/myfm/thin_scroll.hpp"
#include <limits>

#define CHECK(x) do { if (!(x)) qFatal("%s:%d: %s", __FILE__, __LINE__, #x); } while (false)
class ProbeBar final:public QScrollBar {
public:
    using QScrollBar::QScrollBar;
    QStyleOptionSlider option() const {
        QStyleOptionSlider o;initStyleOption(&o);
        // Native QScrollBar::paintEvent presents all its declared controls.
        o.subControls=QStyle::SC_All;
        return o;
    }
};
static constexpr auto scroll=QStyle::CC_ScrollBar;
static constexpr auto thumb=QStyle::SC_ScrollBarSlider;
static constexpr auto addPage=QStyle::SC_ScrollBarAddPage;
static constexpr auto subPage=QStyle::SC_ScrollBarSubPage;
static QRect part(ProbeBar&bar,const QStyleOptionSlider&o,QStyle::SubControl sc){
    return bar.style()->subControlRect(scroll,&o,sc,&bar);
}
static QRect part(ProbeBar&bar,QStyle::SubControl sc){return part(bar,bar.option(),sc);}
static int along(const ProbeBar&bar,QPoint p){return bar.orientation()==Qt::Horizontal?p.x():p.y();}
static void send(ProbeBar&bar,QEvent::Type type,QPoint p,Qt::MouseButton button,Qt::MouseButtons buttons){
    QMouseEvent e(type,QPointF(p),QPointF(bar.mapToGlobal(p)),button,buttons,Qt::NoModifier);
    QApplication::sendEvent(&bar,&e);
}
static void click(ProbeBar&bar,QPoint point){
    send(bar,QEvent::MouseButtonPress,point,Qt::LeftButton,Qt::LeftButton);
    send(bar,QEvent::MouseButtonRelease,point,Qt::LeftButton,Qt::NoButton);
}
static QPalette palette(bool dark){
    QPalette p;
    for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
        p.setColor(group,QPalette::Window,dark?QColor(25,26,27):QColor(245,246,247));
        p.setColor(group,QPalette::Base,dark?QColor(20,21,22):QColor(250,251,252));
        p.setColor(group,QPalette::WindowText,dark?QColor(245,246,247):QColor(25,26,27));
        p.setColor(group,QPalette::Text,p.color(group,QPalette::WindowText));
        p.setColor(group,QPalette::Mid,QColor(120,130,140));
        p.setColor(group,QPalette::Midlight,QColor(150,160,170));
        p.setColor(group,QPalette::Highlight,QColor(30,130,180));
    }
    return p;
}
static void configure(ProbeBar&bar,Qt::LayoutDirection direction,bool inverted,bool custom){
    bar.setFocusPolicy(Qt::NoFocus);bar.setLayoutDirection(direction);
    bar.setInvertedAppearance(inverted);
    bar.resize(bar.orientation()==Qt::Horizontal?QSize(180,custom?6:16):QSize(custom?6:16,180));
    bar.setRange(0,1000);bar.setPageStep(100);bar.setValue(0);bar.show();
}
static void verifyParts(ProbeBar&bar,const QStyleOptionSlider&o){
    QRegion occupied;
    for(auto sc:{thumb,addPage,subPage}){
        const auto r=part(bar,o,sc);
        if(!r.isEmpty()){
            CHECK(o.rect.contains(r));
            CHECK(occupied.intersected(r).isEmpty());
            occupied+=r;
            CHECK(bar.style()->hitTestComplexControl(scroll,&o,r.center(),&bar)==sc);
        }
    }
    CHECK(occupied==QRegion(o.rect));
    CHECK(part(bar,o,QStyle::SC_ScrollBarAddLine).isEmpty());
    CHECK(part(bar,o,QStyle::SC_ScrollBarSubLine).isEmpty());
}
static void verifyPaint(ProbeBar&bar,QPalette::ColorRole trackRole,bool dark,bool hot){
    bar.setPalette(palette(dark));
    auto o=bar.option();
    if(hot){o.state|=QStyle::State_MouseOver;o.activeSubControls=thumb;}
    else{o.state&=~(QStyle::State_MouseOver|QStyle::State_Sunken);o.activeSubControls=QStyle::SC_None;}
    const qreal dpr=bar.devicePixelRatioF();
    QImage image(bar.size()*dpr,QImage::Format_ARGB32_Premultiplied);
    image.setDevicePixelRatio(dpr);image.fill(Qt::transparent);
    {QPainter p(&image);bar.style()->drawComplexControl(scroll,&o,&p,&bar);}
    const auto sample=[&](QPoint p){return image.pixelColor(qFloor((p.x()+.5)*dpr),qFloor((p.y()+.5)*dpr));};
    const QColor track=o.palette.color(trackRole);
    CHECK(sample(part(bar,o,thumb).center())!=track);
    for(auto sc:{addPage,subPage})if(const auto r=part(bar,o,sc);!r.isEmpty())
        CHECK(sample(r.center())==track);
}
struct Receipt {bool endpoints=true,pointer=true,pages=true;};
template<class Style>
static Receipt verifyDirection(Qt::Orientation orientation,Qt::LayoutDirection direction,
                               bool inverted,QPalette::ColorRole trackRole,int minimumThumb){
    ProbeBar bar(orientation),native(orientation);
    auto*style=new Style;style->setParent(&bar);bar.setStyle(style);
    configure(bar,direction,inverted,true);configure(native,direction,inverted,false);
    QApplication::processEvents();
    CHECK(style->pixelMetric(QStyle::PM_ScrollBarExtent,nullptr,&bar)==6);
    CHECK(style->pixelMetric(QStyle::PM_ScrollBarSliderMin,nullptr,&bar)==minimumThumb);
    const int nativeMin=along(native,part(native,thumb).center());
    native.setValue(native.maximum());
    const int nativeMax=along(native,part(native,thumb).center());
    CHECK(nativeMax!=nativeMin);
    const int sign=nativeMax>nativeMin?1:-1;
    const int first=along(bar,part(bar,thumb).center());
    verifyParts(bar,bar.option());
    bar.setValue(bar.maximum());
    const int last=along(bar,part(bar,thumb).center());
    Receipt result;
    result.endpoints=(last-first)*sign>0;
    verifyParts(bar,bar.option());

    // Native pointer mapping and painted thumb must agree. A small movement
    // from minimum must not jump to the far end or leave the cursor behind.
    bar.setValue(bar.minimum());
    const auto start=part(bar,thumb).center();
    const auto target=start+(orientation==Qt::Horizontal?QPoint(8*sign,0):QPoint(0,8*sign));
    CHECK(bar.rect().contains(target));
    send(bar,QEvent::MouseButtonPress,start,Qt::LeftButton,Qt::LeftButton);
    CHECK(bar.isSliderDown());
    send(bar,QEvent::MouseMove,target,Qt::NoButton,Qt::LeftButton);
    const int actual=along(bar,part(bar,thumb).center());
    result.pointer=qAbs(actual-along(bar,target))<=1&&bar.sliderPosition()>0&&bar.sliderPosition()<150;
    send(bar,QEvent::MouseButtonRelease,target,Qt::LeftButton,Qt::NoButton);
    CHECK(!bar.isSliderDown());

    // The logical increase/decrease regions must occupy native physical
    // sides and click exactly one page, independently of painting.
    bar.setValue(500);const auto add=part(bar,addPage),sub=part(bar,subPage);
    const int center=along(bar,part(bar,thumb).center());
    CHECK(!add.isEmpty()&&!sub.isEmpty());
    result.pages=(along(bar,add.center())-center)*sign>0&&
                 (along(bar,sub.center())-center)*sign<0;
    click(bar,add.center());CHECK(bar.value()==600);
    bar.setValue(500);click(bar,sub.center());CHECK(bar.value()==400);
    bar.setValue(500);verifyParts(bar,bar.option());
    for(bool dark:{false,true})for(bool hot:{false,true})verifyPaint(bar,trackRole,dark,hot);

    auto tiny=bar.option();
    tiny.rect=orientation==Qt::Horizontal?QRect(2,3,5,1):QRect(2,3,1,5);
    CHECK(part(bar,tiny,thumb)==tiny.rect);
    CHECK(part(bar,tiny,addPage).isEmpty()&&part(bar,tiny,subPage).isEmpty());
    tiny.rect=QRect();CHECK(part(bar,tiny,thumb).isEmpty());
    auto wide=bar.option();
    wide.minimum=std::numeric_limits<int>::min();
    wide.maximum=std::numeric_limits<int>::max();
    wide.pageStep=std::numeric_limits<int>::max();
    wide.sliderPosition=0;verifyParts(bar,wide);
    auto single=bar.option();single.minimum=single.maximum=7;single.sliderPosition=7;
    CHECK(part(bar,single,thumb)==single.rect);
    CHECK(part(bar,single,addPage).isEmpty()&&part(bar,single,subPage).isEmpty());
    return result;
}
int main(int argc,char**argv){
    QApplication app(argc,argv);app.setStyle(QStyleFactory::create("Fusion"));
    int failures=0,cases=0;
    for(auto orientation:{Qt::Vertical,Qt::Horizontal})
      for(auto direction:{Qt::LeftToRight,Qt::RightToLeft})
        for(bool inverted:{false,true}){
            const auto common=verifyDirection<smallthingz::ScopedWindowScrollStyle>(
                orientation,direction,inverted,QPalette::Window,24);
            const auto fm=verifyDirection<ThinScrollStyle>(
                orientation,direction,inverted,QPalette::Base,20);
            for(auto item:{qMakePair("common",common),qMakePair("myfm",fm)}){
                const auto&r=item.second;++cases;
                if(!r.endpoints||!r.pointer||!r.pages){
                    ++failures;
                    qWarning("SCROLL_DIRECTION_FAIL %s orientation=%s direction=%s inverted=%d endpoints=%d pointer=%d pages=%d",
                        item.first,orientation==Qt::Horizontal?"H":"V",direction==Qt::RightToLeft?"RTL":"LTR",
                        inverted,r.endpoints,r.pointer,r.pages);
                }
            }
        }
    qInfo("SMALLTHINGZ_NATIVE_SCROLL_GEOMETRY cases=%d failures=%d",cases,failures);
    return failures?1:0;
}
