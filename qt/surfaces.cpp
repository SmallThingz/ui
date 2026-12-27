#include <smallthingz/widgets.hpp>
#include "smallthingz/surface_color.hpp"
#include <QEvent>
#include <QImage>
#include <QPaintEvent>
#include <QPainter>

namespace smallthingz {
QColor surface(const QPalette &p, Surface role)
{
    return detail::surfaceColor(p, role);
}

int spacing(const QWidget &widget)
{
    return qMax(1, qRound(widget.fontMetrics().height() / 4.0));
}

Panel::Panel(Surface role, QWidget *parent, QBoxLayout::Direction direction)
    : QWidget(parent), role_(role), layout_(new QBoxLayout(direction, this))
{
    if (role == Surface::Content)
        setForegroundRole(QPalette::Text);
    adjustSpacing();
}

void Panel::adjustSpacing()
{
    const int gap = spacing(*this);
    layout_->setSpacing(gap);
    layout_->setContentsMargins(gap, gap, gap, gap);
}

void Panel::changeEvent(QEvent *event)
{
    QWidget::changeEvent(event);
    if (event->type() == QEvent::FontChange || event->type() == QEvent::StyleChange)
        adjustSpacing();
}

// Same deterministic tile and phase as ProceduralNoise.kt and NoiseTexture.kt.
// Keep the palette fill live and cache just one transparent tile for all panels.
static const QBrush &grain()
{
    static const QBrush tile = [] {
        QImage image(1024, 1024, QImage::Format_ARGB32_Premultiplied);
        quint32 state = 0x52455642;
        for (int y = 0; y < image.height(); ++y) {
            auto row = reinterpret_cast<QRgb *>(image.scanLine(y));
            for (int x = 0; x < image.width(); ++x) {
                state ^= state << 13;
                state ^= state >> 17;
                state ^= state << 5;
                const auto sample = (state >> 1) % 26;
                const int ink = sample < 13 ? 0 : 255;
                row[x] = qPremultiply(qRgba(ink, ink, ink, 5 + sample % 13));
            }
        }
        return QBrush(image);
    }();
    return tile;
}

void Panel::paintEvent(QPaintEvent *event)
{
    QPainter painter(this);
    const auto fill = surface(palette(), role_);
    painter.fillRect(event->rect(), fill);
    const bool page = role_ == Surface::Content;
    const bool dark = palette().base().color().lightness() < 128;
    painter.setOpacity(dark ? (page ? 1.0 : .50) : (page ? .22 : .20));
    auto texture = grain();
    QTransform phase;
    phase.scale(1.0 / devicePixelRatioF(), 1.0 / devicePixelRatioF());
    if (!page) phase.translate((0x5A17 * 37) % 1024, (0x5A17 * 61) % 1024);
    texture.setTransform(phase);
    painter.fillRect(event->rect(), texture);
}
}
