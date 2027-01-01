#include <smallthingz/sharp_style.hpp>
#include <smallthingz/system_palette.hpp>
#include <smallthingz/chrome.hpp>
#include <smallthingz/overview.hpp>
#include <smallthingz/chrome_metrics.hpp>
#include <smallthingz/desktop_ui.hpp>
#include <QEventLoop>
#include <QTimer>

#define CHECK(expr) do { if (!(expr)) qFatal("Failed: " #expr); } while (false)

// Verify actual widget paint through SharpMenuStyle, rather than calling
// the ScrollStyle base directly (which would miss a dispatch regression).
static void verifySharpScrollPaint(QApplication &app, smallthingz::SharpMenuStyle *style)
{
    const auto original = app.palette();
    QWidget host;
    host.resize(240, 240);
    host.setAutoFillBackground(true);
    QScrollBar vertical(Qt::Vertical, &host), horizontal(Qt::Horizontal, &host);
    smallthingz::useSlimBar(&vertical);
    smallthingz::useSlimBar(&horizontal);
    vertical.setGeometry(200, 10, 6, 180);
    horizontal.setGeometry(10, 200, 180, 6);
    for (auto *bar : {&vertical, &horizontal}) {
        bar->setRange(0, 2000);
        bar->setPageStep(300);
        bar->setValue(600);
    }
    host.show();
    QApplication::processEvents();
    for (bool dark : {true, false}) {
        auto palette = original;
        const QColor base = dark ? QColor(43, 47, 51) : QColor(238, 241, 244);
        const QColor text = dark ? QColor(235, 238, 241) : QColor(22, 26, 30);
        const QColor mid = dark ? QColor(115, 125, 135) : QColor(93, 102, 111);
        palette.setColor(QPalette::Base, base);
        palette.setColor(QPalette::Text, text);
        palette.setColor(QPalette::Mid, mid);
        // Distinguish a native Window-derived track from the content Base.
        palette.setColor(QPalette::Window, QColor(205, 22, 112));
        app.setPalette(palette);
        QApplication::processEvents();
        for (auto *bar : {&vertical, &horizontal}) {
            QStyleOptionSlider opt;
            opt.initFrom(bar);
            opt.rect = bar->rect();
            opt.orientation = bar->orientation();
            opt.minimum = bar->minimum();
            opt.maximum = bar->maximum();
            opt.sliderPosition = bar->sliderPosition();
            opt.sliderValue = bar->value();
            opt.pageStep = bar->pageStep();
            opt.singleStep = bar->singleStep();
            opt.upsideDown = bar->invertedAppearance();
            opt.subControls = QStyle::SC_All;
            const auto slider = style->subControlRect(QStyle::CC_ScrollBar, &opt, QStyle::SC_ScrollBarSlider, bar);
            const auto track = style->subControlRect(QStyle::CC_ScrollBar, &opt, QStyle::SC_ScrollBarAddPage, bar);
            const bool isVertical = bar->orientation() == Qt::Vertical;
            CHECK(!track.isEmpty() && (isVertical ? slider.width() : slider.height()) == 6);
            CHECK(style->hitTestComplexControl(QStyle::CC_ScrollBar, &opt, slider.center(), bar) == QStyle::SC_ScrollBarSlider);
            const auto pixmap = bar->grab();
            const auto image = pixmap.toImage();
            const auto dpr = pixmap.devicePixelRatio();
            CHECK(!image.isNull());
            auto pixel = [&](QPoint point) {
                return image.pixelColor(qBound(0, qFloor((point.x() + .5) * dpr), image.width() - 1),
                                        qBound(0, qFloor((point.y() + .5) * dpr), image.height() - 1));
            };
            const auto leading = pixel(isVertical ? QPoint(slider.left(), slider.center().y())
                                                  : QPoint(slider.center().x(), slider.top()));
            const auto trailing = pixel(isVertical ? QPoint(slider.right(), slider.center().y())
                                                   : QPoint(slider.center().x(), slider.bottom()));
            CHECK(pixel(track.center()).rgba() == base.rgba());
            CHECK(leading.rgba() != base.rgba() && trailing.rgba() == mid.rgba());
            CHECK(leading.rgba() != trailing.rgba());
        }
    }
    app.setPalette(original);
    qInfo("SMALLTHINGZ_QT_SHARP_SCROLL_PAINT_PASS");
}

static void verifyUniformMenuSurface(QApplication &app)
{
    const auto original=app.palette();
    // Actual menu paint: use deliberately distinct Disabled surfaces to expose
    // accidental per-action background ownership in either light or dark mode.
    for (const bool dark : {false,true}) {
        auto palette=original;
        const QColor background=dark?QColor(36,40,44):QColor(228,232,236);
        const QColor disabledBackground=dark?QColor(78,82,86):QColor(190,194,198);
        const QColor base=dark?QColor(12,16,20):QColor(250,252,254);
        for(const auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}) {
            palette.setColor(group,QPalette::Base,base);
            palette.setColor(group,QPalette::Window,group==QPalette::Disabled?disabledBackground:background);
            palette.setColor(group,QPalette::WindowText,dark?Qt::white:Qt::black);
        }
        app.setPalette(palette);
        QMenu menu;
        auto* enabled=menu.addAction("Enabled");
        auto* disabled=menu.addAction("Disabled");
        disabled->setEnabled(false);
        auto* separator=menu.addSeparator();
        menu.addAction("Another");
        menu.resize(menu.sizeHint());
        menu.setActiveAction(nullptr);
        const auto pixmap=menu.grab();
        const auto image=pixmap.toImage();
        const auto dpr=pixmap.devicePixelRatio();
        const auto expected=smallthingz::ChromePalette::color(palette,menu.palette().currentColorGroup(),
            smallthingz::ChromePalette::Region::Chrome);
        CHECK(expected!=disabledBackground);
        for(auto* action:{enabled,disabled,separator}) {
            const auto row=menu.actionGeometry(action);
            CHECK(!row.isEmpty());
            const QPoint sample(qFloor((row.left()+3.5)*dpr),qFloor((row.center().y()+.5)*dpr)); // before glyph, text and separator line
            CHECK(image.rect().contains(sample));
            CHECK(image.pixelColor(sample).rgba()==expected.rgba());
        }
    }
    app.setPalette(original);
    qInfo("SMALLTHINGZ_QT_MENU_SURFACE_PASS");
}

int main(int argc, char **argv)
{
    QApplication app(argc, argv);
    using namespace smallthingz;
    static_assert(chromeNormal == ChromeMetrics::from(16, 22, 16, 16));
    static_assert(chromeNormal != chromeLarge);
    auto *style = new SharpMenuStyle(QStyleFactory::create("Fusion"));
    app.setStyle(style);
    auto palette = app.palette();
    palette.setColor(QPalette::Window, Qt::black);
    palette.setColor(QPalette::Base, Qt::black);
    palette.setColor(QPalette::Text, Qt::white);
    app.setPalette(palette);
    refreshTooltipPalette(palette);
    const auto chrome = ChromePalette::color(palette, ChromePalette::Region::Chrome);
    CHECK(chrome != Qt::black);
    CHECK(QToolTip::palette().color(QPalette::ToolTipBase) == chrome);

    WindowMenuBar bar;
    auto *menu = bar.addMenu("File");
    compact(*menu);
    CHECK(menu->style() == style);
    menu->addAction("Open");
    menu->resize(menu->sizeHint());
    CHECK(menu->grab().toImage().pixelColor(2, 2).rgba() == chrome.rgba());

    QAbstractScrollArea list;
    auto *vertical = list.verticalScrollBar();
    auto *horizontal = list.horizontalScrollBar();
    vertical->setRange(0, 100);
    vertical->setValue(35);
    vertical->setTracking(false);
    useSlimBars(list, "closedBuffersScrollBar");
    for (auto *axis : {vertical, horizontal}) {
        CHECK(axis->objectName() == "closedBuffersScrollBar");
        CHECK(style->pixelMetric(QStyle::PM_ScrollBarExtent, nullptr, axis) == 6);
    }
    useSlimBars(list, "historyVerticalScrollBar", "historyHorizontalScrollBar");
    CHECK(list.verticalScrollBar() == vertical && list.horizontalScrollBar() == horizontal);
    CHECK(vertical->objectName() == "historyVerticalScrollBar");
    CHECK(horizontal->objectName() == "historyHorizontalScrollBar");
    CHECK(vertical->value() == 35 && !vertical->hasTracking());
    CHECK(!list.viewport()->property("smallthingzSlim").isValid());

    QScrollBar scroll(Qt::Vertical);
    CHECK(style->pixelMetric(QStyle::PM_ScrollBarExtent, nullptr, &scroll) ==
          style->baseStyle()->pixelMetric(QStyle::PM_ScrollBarExtent, nullptr, &scroll));
    useSlimBar(&scroll);
    CHECK(style->pixelMetric(QStyle::PM_ScrollBarExtent, nullptr, &scroll) == 6);
    QStyleOptionSlider opt;
    opt.rect = QRect(0, 0, 6, 200);
    opt.orientation = Qt::Vertical;
    opt.maximum = 100;
    opt.pageStep = 10;
    opt.sliderPosition = 50;
    auto rect = style->subControlRect(QStyle::CC_ScrollBar, &opt, QStyle::SC_ScrollBarSlider, &scroll);
    CHECK(rect.height() >= 24 && opt.rect.contains(rect));
    CHECK(style->hitTestComplexControl(QStyle::CC_ScrollBar, &opt, rect.center(), &scroll)
          == QStyle::SC_ScrollBarSlider);
    verifySharpScrollPaint(app, style);
    verifyUniformMenuSurface(app);
    // The default legacy fixtures above remain unchanged. Exercise the
    // actual owned DesktopUi observer, not a test-only role switch.
    CHECK(!ChromePalette::nativeRolePalette);
    DesktopThemeOptions options;
    options.nativePaletteRoles=true;
    options.systemChromePolicy=DesktopSystemChromePolicy::KdeFallbackOnly;
    DesktopUi desktopUi(app,options);
    CHECK(ChromePalette::nativeRolePalette);
    QWidget owned;
    int paletteRevisions=0;
    desktopUi.observeRevision(owned,[&](EffectiveThemeRevision change){
        if(change.paletteChanged)++paletteRevisions;
    });
    auto *box=new QVBoxLayout(&owned);
    auto *primary=new QPushButton;
    auto *disabled=new QPushButton;
    for(auto *button:{primary,disabled}){
        button->setProperty("smallthingzPrimary",true);
        button->setMinimumSize(100,40);
        box->addWidget(button);
    }
    disabled->setEnabled(false);
    owned.resize(180,140);owned.show();
    ChromeMenu liveMenu(&owned);
    auto *selected=liveMenu.addAction("Selected");
    auto *unavailable=liveMenu.addAction("Unavailable");
    unavailable->setEnabled(false);
    liveMenu.addAction("Other");
    auto pump=[]{
        for(int i=0;i<12;++i)QApplication::processEvents();
    };
    auto buttonPixel=[](QWidget *widget){
        const auto pixmap=widget->grab();
        const auto image=pixmap.toImage();
        return image.pixelColor(image.width()/2,image.height()/2).rgb();
    };
    auto menuPixel=[&](QAction *action){
        const auto row=liveMenu.actionGeometry(action);
        CHECK(!row.isEmpty());
        const auto pm=liveMenu.grab();const auto image=pm.toImage();const auto dpr=pm.devicePixelRatio();
        const QPoint point(qFloor((row.left()+3.5)*dpr),qFloor((row.center().y()+.5)*dpr));
        CHECK(image.rect().contains(point));
        return image.pixelColor(point).rgb();
    };
    // Light, same-light different accent, dark, back to light; distinct
    // groups expose accidental use of a cached or Disabled window surface.
    QPalette light;
    for(int step=0;step<4;++step){
        auto p=app.palette();
        const bool dark=step==2;
        for(auto g:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
            const int i=int(g);
            p.setColor(g,QPalette::Window,dark?QColor(22+i,31+i,36+i):QColor(211+i,220+i,229+i));
            p.setColor(g,QPalette::WindowText,dark?QColor(228-i,229-i,230-i):QColor(20+i,22+i,24+i));
            p.setColor(g,QPalette::Base,dark?QColor(31+i,42+i,48+i):QColor(244-i,245-i,246-i));
            p.setColor(g,QPalette::AlternateBase,dark?QColor(40+i,51+i,56+i):QColor(231-i,232-i,233-i));
            p.setColor(g,QPalette::Highlight,step==1?QColor(146+i,35+i,102+i):dark?QColor(15+i,98+i,158+i):QColor(64+i,108+i,174+i));
            p.setColor(g,QPalette::HighlightedText,QColor(240-i,241-i,242-i));
            p.setColor(g,QPalette::Button,dark?QColor(49+i,60+i,66+i):QColor(220-i,221-i,222-i));
            p.setColor(g,QPalette::ButtonText,dark?QColor(223-i,224-i,225-i):QColor(26+i,27+i,28+i));
            p.setColor(g,QPalette::ToolTipBase,dark?QColor(70+i,77+i,84+i):QColor(247-i,235-i,203-i));
            p.setColor(g,QPalette::ToolTipText,dark?QColor(230-i,231-i,232-i):QColor(30+i,31+i,32+i));
        }
        if(step==0)light=p;
        if(step==3)p=light;
        const auto previous=paletteRevisions;
        app.setPalette(p);pump();
        CHECK(app.palette()==p);
        if(paletteRevisions!=previous+1)qFatal("Native palette revision step=%d changed expected=%d actual=%d",step,previous+1,paletteRevisions);
        if(step==0){
            liveMenu.popup(owned.mapToGlobal(QPoint(0,owned.height())));
            pump();liveMenu.setActiveAction(selected);pump();
        }
        CHECK(liveMenu.isVisible()&&liveMenu.activeAction()==selected);
        CHECK(!liveMenu.chromeRefreshPending());
        CHECK(buttonPixel(primary)==p.color(primary->palette().currentColorGroup(),QPalette::Highlight).rgb());
        CHECK(buttonPixel(disabled)==p.color(QPalette::Disabled,QPalette::Button).rgb());
        const auto group=liveMenu.isActiveWindow()?QPalette::Active:QPalette::Inactive;
        CHECK(menuPixel(selected)==p.color(group,QPalette::Highlight).rgb());
        CHECK(menuPixel(unavailable)==p.color(group,QPalette::Window).rgb());
        for(auto g:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
            CHECK(ChromePalette::color(p,g,ChromePalette::Region::Chrome)==p.color(g,QPalette::Window));
            CHECK(ChromePalette::color(p,g,ChromePalette::Region::Side)==p.color(g,QPalette::AlternateBase));
            const auto utility=ChromePalette::palette(p,ChromePalette::Region::Side);
            CHECK(utility.color(g,QPalette::WindowText)==p.color(g,QPalette::Text));
            CHECK(utility.color(g,QPalette::Base)==p.color(g,QPalette::Base));
            CHECK(QToolTip::palette().color(g,QPalette::ToolTipBase)==p.color(g,QPalette::ToolTipBase));
            CHECK(QToolTip::palette().color(g,QPalette::ToolTipText)==p.color(g,QPalette::ToolTipText));
        }
        app.setPalette(p);pump();
        if(paletteRevisions!=previous+1)qFatal("Native palette revision step=%d duplicate expected=%d actual=%d",step,previous+1,paletteRevisions);
        // Also cross the existing event-driven platform refresh deadline:
        // it must not publish the same effective palette a second time.
        QEventLoop settled;QTimer::singleShot(150,&settled,&QEventLoop::quit);settled.exec();pump();
        CHECK(app.palette()==p);
        if(paletteRevisions!=previous+1)qFatal("Native palette revision step=%d settled expected=%d actual=%d",step,previous+1,paletteRevisions);
    }
    liveMenu.close();
    desktopUi.observeRevision(owned,{});
    qInfo("SMALLTHINGZ_QT_NATIVE_ROLE_LIVE_PALETTE_PASS");
}
