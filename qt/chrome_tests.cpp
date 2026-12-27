#include <smallthingz/sharp_style.hpp>
#include <smallthingz/system_palette.hpp>
#include <smallthingz/chrome.hpp>
#include <smallthingz/overview.hpp>
#include <smallthingz/chrome_metrics.hpp>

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
}
