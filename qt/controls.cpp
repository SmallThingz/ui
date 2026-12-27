#include <smallthingz/widgets.hpp>
#include <QApplication>
#include <QEvent>
#include <QPainter>
#include <QPainterPath>
#include <QIconEngine>
#include <QProxyStyle>
#include <QStyleOption>

namespace smallthingz {
// Draw the common actions with one stroke weight, even without a desktop theme.
namespace {
class Symbol final : public QIconEngine {
    QPainterPath path;
public:
    explicit Symbol(const QPainterPath &p) : path(p) {}
    QIconEngine *clone() const override { return new Symbol(path); }
    void paint(QPainter *p, const QRect &rect, QIcon::Mode mode, QIcon::State) override
    {
        p->save();
        p->setRenderHint(QPainter::Antialiasing);
        p->translate(rect.center() + QPointF(.5,.5));
        const auto scale = qMin(rect.width(), rect.height()) / 24.;
        p->scale(scale,scale);
        p->translate(-12,-12);
        const auto group = mode == QIcon::Disabled ? QPalette::Disabled : QPalette::Active;
        const auto role = mode == QIcon::Selected ? QPalette::HighlightedText : QPalette::WindowText;
        p->setPen(QPen(qApp->palette().color(group,role),2,Qt::SolidLine,Qt::RoundCap,Qt::RoundJoin));
        p->setBrush(Qt::NoBrush);
        p->drawPath(path);
        p->restore();
    }
    QPixmap pixmap(const QSize &size,QIcon::Mode mode,QIcon::State state) override
    {
        QPixmap image(size);
        image.fill(Qt::transparent);
        QPainter p(&image);
        paint(&p,image.rect(),mode,state);
        return image;
    }
};

QIcon symbol(const QString &name)
{
    QPainterPath s;
    auto line = [&](int x,int y,int u,int v){ s.moveTo(x,y); s.lineTo(u,v); };
    if (name=="preferences-system") {
        for (int i=0;i<8;++i) {
            QTransform rotate;
            rotate.translate(12,12);
            rotate.rotate(45*i);
            if (!i) s.moveTo(rotate.map(QPointF(-1.6,-10)));
            s.lineTo(rotate.map(QPointF(1.6,-10)));
            s.lineTo(rotate.map(QPointF(2.3,-7.4)));
            s.lineTo(rotate.map(QPointF(3.6,-6.9)));
            s.lineTo(rotate.map(QPointF(5.94,-8.2)));
        }
        s.closeSubpath();
        s.addEllipse(QPointF(12,12),3,3);
    } else if (name=="view-refresh") {
        s.arcMoveTo(4,4,16,16,45);
        s.arcTo(4,4,16,16,45,295);
        line(20,2,20,7); s.lineTo(15,7);
    } else if (name=="view-more") {
        for(int x:{5,12,19}) s.addEllipse(QPointF(x,12),.8,.8);
    } else if (name=="view-reveal" || name=="view-conceal") {
        s.moveTo(2,12); s.cubicTo(7,3,17,3,22,12); s.cubicTo(17,21,7,21,2,12);
        s.addEllipse(QPointF(12,12),2.7,2.7);
        if(name=="view-conceal") line(3,3,21,21);
    } else if (name=="edit-copy") {
        s.addRoundedRect(8,8,13,13,2,2);
        line(15,4,15,3); s.lineTo(3,3); s.lineTo(3,15); s.lineTo(4,15);
    } else if (name=="edit-delete") {
        line(3,6,21,6); line(9,3,15,3);
        line(5,6,6,21); s.lineTo(18,21); s.lineTo(19,6);
        line(10,10,10,17); line(14,10,14,17);
    } else if (name=="document-edit") {
        line(3,21,4,16); s.lineTo(17,3); s.lineTo(21,7); s.lineTo(8,20); s.closeSubpath();
        line(14,6,18,10);
    } else if (name=="document-new") {
        line(5,2,14,2); s.lineTo(19,7); s.lineTo(19,22); s.lineTo(5,22); s.closeSubpath();
        line(14,2,14,7); s.lineTo(19,7);
        line(9,14,15,14); line(12,11,12,17);
    } else if (name=="system-lock-screen") {
        s.addRoundedRect(5,10,14,11,2,2);
        line(8,10,8,7); s.arcTo(8,3,8,8,180,-180); s.lineTo(16,10);
        line(12,14,12,17);
    } else if (name=="edit-undo") {
        line(8,4,3,9); s.lineTo(8,14); line(3,9,14,9);
        s.cubicTo(23,9,23,20,14,20); s.lineTo(10,20);
    } else if (name=="go-previous") {
        line(10,5,3,12); s.lineTo(10,19); line(3,12,21,12);
    } else if (name=="list-add" || name=="list-remove") {
        line(4,12,20,12);
        if (name=="list-add") line(12,4,12,20);
    } else if (name=="folder") {
        line(2,5,10,5); s.lineTo(12,8); s.lineTo(22,8); s.lineTo(22,20); s.lineTo(2,20); s.closeSubpath();
    } else if (name=="drive-harddisk") {
        s.addRoundedRect(2,13,20,7,2,2); line(3,13,6,4); s.lineTo(18,4); s.lineTo(21,13); line(16,16,18,16);
    } else if (name=="computer") {
        s.addRoundedRect(2,4,20,13,1,1); line(12,17,12,21); line(8,21,16,21);
    } else if (name=="phone") {
        s.addRoundedRect(6,2,12,20,2,2); line(11,18,13,18);
    } else return {};
    return QIcon(new Symbol(s));
}
}
QIcon systemIcon(const QWidget &widget, const QString &name, QStyle::StandardPixmap fallback)
{
    auto icon = symbol(name);
    if (!icon.isNull()) return icon;
    icon = QIcon::fromTheme(name);
    return icon.isNull() ? widget.style()->standardIcon(fallback, nullptr, &widget) : icon;
}

IconButton::IconButton(const QString &label, const QString &themeName,
                       QStyle::StandardPixmap fallback, QWidget *parent)
    : QToolButton(parent), name_(themeName), fallback_(fallback)
{
    setText(label);
    setAccessibleName(label);
    setToolTip(label);
    setAutoRaise(true);
    refresh();
}

void IconButton::refresh()
{
    setIcon(systemIcon(*this, name_, fallback_));
    const int side = qMax(fontMetrics().height(),
                          style()->pixelMetric(QStyle::PM_SmallIconSize, nullptr, this));
    setIconSize(QSize(side, side));
}

void IconButton::changeEvent(QEvent *event)
{
    QToolButton::changeEvent(event);
    switch (event->type()) {
    case QEvent::FontChange:
    case QEvent::PaletteChange:
    case QEvent::StyleChange:
    case QEvent::ThemeChange:
        refresh();
        break;
    default:
        break;
    }
}

namespace {
class CompactStyle final : public QProxyStyle {
public:
    int pixelMetric(PixelMetric metric, const QStyleOption *option, const QWidget *widget) const override
    {
        const int native = QProxyStyle::pixelMetric(metric, option, widget);
        if (widget && (metric == PM_MenuVMargin || metric == PM_MenuHMargin))
            return qMin(native, spacing(*widget) / 2);
        return native;
    }

    void drawControl(ControlElement element, const QStyleOption *option, QPainter *painter,
                     const QWidget *widget) const override
    {
        if (element == CE_MenuItem) {
            if (auto menu = qstyleoption_cast<const QStyleOptionMenuItem *>(option)) {
                if (menu->state & State_Selected && menu->state & State_Enabled) {
                    QStyleOptionMenuItem item(*menu);
                    fill(item, painter);
                    item.palette.setBrush(QPalette::Button, item.palette.highlight());
                    item.palette.setBrush(QPalette::Window, item.palette.highlight());
                    item.palette.setBrush(QPalette::ButtonText, item.palette.highlightedText());
                    item.palette.setBrush(QPalette::WindowText, item.palette.highlightedText());
                    QProxyStyle::drawControl(element, &item, painter, widget);
                    return;
                }
            }
        } else if (element == CE_ItemViewItem) {
            if (auto view = qstyleoption_cast<const QStyleOptionViewItem *>(option)) {
                if (view->state & (State_Selected | State_MouseOver)) {
                    QStyleOptionViewItem item(*view);
                    item.features &= ~QStyleOptionViewItem::Alternate;
                    item.backgroundBrush = Qt::NoBrush;
                    fill(item, painter);
                    QProxyStyle::drawControl(element, &item, painter, widget);
                    return;
                }
            }
        }
        QProxyStyle::drawControl(element, option, painter, widget);
    }

private:
    static void fill(QStyleOption &item, QPainter *painter)
    {
        auto color = item.palette.highlight().color();
        if (item.state & State_Selected)
            item.palette.setBrush(QPalette::Text, item.palette.highlightedText());
        else
            color.setAlphaF(color.alphaF() * 0.15f);
        painter->fillRect(item.rect, color);
        // Keep keyboard focus, checkmarks, shortcuts and text drawing native.
        item.state &= ~(State_Selected | State_MouseOver);
    }
};

bool apply(QWidget &widget)
{
    if (dynamic_cast<CompactStyle *>(widget.style()))
        return true;
    // QProxyStyle owns its base. Never take ownership of a borrowed style.
    if (widget.testAttribute(Qt::WA_SetStyle) || widget.style() != QApplication::style()
        || dynamic_cast<QProxyStyle *>(widget.style()))
        return false;
    auto style = new CompactStyle;
    style->setParent(&widget);
    widget.setStyle(style);
    return true;
}
}

void compact(QAbstractItemView &view)
{
    if (!apply(view)) return;
    view.setFrameShape(QFrame::NoFrame);
    view.setMouseTracking(true);
    view.setHorizontalScrollMode(QAbstractItemView::ScrollPerPixel);
    view.setVerticalScrollMode(QAbstractItemView::ScrollPerPixel);
}

void compact(QMenu &menu)
{
    apply(menu);
}

void scrollContent(QScrollArea &area, QWidget *content)
{
    area.setFrameShape(QFrame::NoFrame);
    area.setWidgetResizable(true);
    area.setWidget(content);
}
}
