#include <smallthingz/widgets.hpp>
#include <QApplication>
#include <QAbstractSpinBox>
#include <QLineEdit>
#include <QDialogButtonBox>
#include <QPushButton>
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
    } else if (name=="window-close") {
        line(5,5,19,19); line(5,19,19,5);
    } else if (name=="media-playback-start") {
        line(6,3,20,12); s.lineTo(6,21); s.closeSubpath();
    } else if (name=="media-playback-pause") {
        s.addRect(5,4,4,16); s.addRect(15,4,4,16);
    } else if (name=="download") {
        line(12,2,12,15); line(6,9,12,15); s.lineTo(18,9);
        line(3,16,3,21); s.lineTo(21,21); s.lineTo(21,16);
    } else if (name=="view-list-details") {
        for (int y : {5,12,19}) { line(3,y,5,y); line(10,y,21,y); }
    } else if (name=="emblem-ok") {
        line(3,12,9,18); s.lineTo(21,5);
    } else if (name=="dialog-warning") {
        line(2,21,12,3); s.lineTo(22,21); s.closeSubpath();
        line(12,10,12,14); line(12,17,12,17);
    } else if (name=="package-x-generic") {
        line(3,7,12,2); s.lineTo(21,7); s.lineTo(21,17); s.lineTo(12,22);
        s.lineTo(3,17); s.closeSubpath();
        line(3,7,12,12); s.lineTo(21,7); line(12,12,12,22); line(8,5,16,9);
    } else if (name=="audio-x-generic") {
        line(9,18,9,5); s.lineTo(21,3); s.lineTo(21,16);
        s.addEllipse(3,15,6,6); s.addEllipse(15,13,6,6);
    } else if (name=="video-x-generic") {
        s.addRoundedRect(2,4,20,16,2,2);
        line(10,8,16,12); s.lineTo(10,16); s.closeSubpath();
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
    } else if (name=="bookmarks") {
        line(5,21,5,4); s.lineTo(19,4); s.lineTo(19,21); s.lineTo(12,16); s.closeSubpath();
    } else if (name=="go-next") {
        line(14,5,21,12); s.lineTo(14,19); line(21,12,3,12);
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
    } else if (name=="notifications" || name=="notification-active") {
        s.moveTo(4,17); s.cubicTo(8,12,3,5,12,4);
        s.cubicTo(21,5,16,12,20,17); s.closeSubpath();
        line(12,2,12,4); s.moveTo(10,20); s.quadTo(12,23,14,20);
        if (name=="notification-active") { line(2,8,4,4); line(20,4,22,8); }
    } else if (name=="dialog-password") {
        s.addEllipse(QPointF(8,8),5,5); line(12,12,21,21); line(17,17,20,14);
        line(20,20,22,18); s.addEllipse(QPointF(7,7),.5,.5);
    } else if (name=="edit-find") {
        s.addEllipse(QPointF(10,10),7,7); line(15,15,21,21);
    } else if (name=="document-properties") {
        s.addRoundedRect(4,3,16,18,1,1); line(8,8,16,8); line(8,12,16,12); line(8,16,12,16);
    } else if (name=="wallet") {
        s.addRoundedRect(2,5,20,14,2,2); line(3,10,21,10); line(6,15,10,15);
    } else if (name=="user-identity") {
        s.addEllipse(QPointF(12,8),4,4); s.moveTo(4,21); s.cubicTo(4,12,20,12,20,21);
    } else if (name=="clock") {
        s.addEllipse(QPointF(12,12),9,9); line(12,6,12,12); s.lineTo(16,14);
    } else if (name=="view-grid") {
        for (int x : {3,14}) for (int y : {3,14}) s.addRect(x,y,7,7);
    } else if (name=="vault") {
        s.addRoundedRect(2,2,20,20,3,3);
        line(6,3,6,21); line(20,7,22,7); line(20,17,22,17);
        s.addEllipse(QPointF(13,11),3,3); line(13,14,13,17);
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

QSize SummaryDelegate::sizeHint(const QStyleOptionViewItem &o, const QModelIndex &) const
{
    return {1, qMax(44, o.fontMetrics.height()*2+14)};
}

void SummaryDelegate::paint(QPainter *p, const QStyleOptionViewItem &option, const QModelIndex &index) const
{
    auto o = option;
    initStyleOption(&o,index);
    const auto title = o.text;
    const auto subtitle = index.data(Subtitle).toString();
    const auto icon = o.icon;
    o.text.clear();
    o.icon = {};
    o.features &= ~QStyleOptionViewItem::HasDecoration;
    const auto style = o.widget ? o.widget->style() : QApplication::style();
    p->save();
    p->setClipRect(o.rect, Qt::IntersectClip);
    style->drawControl(QStyle::CE_ItemViewItem, &o, p, o.widget);
    const bool selected = o.state & QStyle::State_Selected;
    const auto group = !(o.state & QStyle::State_Enabled) ? QPalette::Disabled :
        o.state & QStyle::State_Active ? QPalette::Active : QPalette::Inactive;
    auto area = o.rect.adjusted(10,0,-10,0);
    auto visual = [&](QRect r) { return QStyle::visualRect(o.direction,o.rect,r); };
    const int h = o.fontMetrics.height();
    if (!icon.isNull()) {
        const int width = qMax(18,h+3);
        icon.paint(p,visual(QRect(area.left(),area.center().y()-width/2,width,width)),
                   Qt::AlignCenter,selected ? QIcon::Selected : QIcon::Normal);
        area.adjust(width+10,0,0,0);
    }
    p->setPen(o.palette.color(group, selected ? QPalette::HighlightedText : QPalette::Text));
    auto draw = [&](const QString &text,int y,bool bold) {
        auto font = o.font;
        font.setBold(bold);
        p->setFont(font);
        const QRect r(area.left(),y,area.width(),h+2);
        p->drawText(visual(r), Qt::AlignLeading|Qt::AlignVCenter,
                    p->fontMetrics().elidedText(text,Qt::ElideRight,qMax(0,r.width())));
    };
    const int center = area.center().y();
    draw(title, center - (subtitle.isEmpty() ? h/2 : h+1),true);
    if (!subtitle.isEmpty()) {
        if (!selected) p->setOpacity(.78);
        draw(subtitle,center,false);
    }
    p->restore();
}

QSize FlatHeader::sizeHint() const
{
    auto hint = QHeaderView::sizeHint();
    hint.setHeight(qMax(hint.height(), fontMetrics().height() + 3 * spacing(*this)));
    return hint;
}

void FlatHeader::paintSection(QPainter *painter, const QRect &rect, int logicalIndex) const
{
    QStyleOptionHeader option;
    initStyleOption(&option);
    option.rect = rect;
    initStyleOptionForIndex(&option, logicalIndex);
    painter->save();
    painter->setClipRect(rect, Qt::IntersectClip);
    painter->fillRect(rect, surface(option.palette, Surface::Side));
    const int inset = spacing(*this);
    option.rect = rect.adjusted(inset, 0, -inset, 0);
    if (option.sortIndicator != QStyleOptionHeader::None) {
        auto arrow = option;
        arrow.rect = style()->subElementRect(QStyle::SE_HeaderArrow, &option, this);
        style()->drawPrimitive(QStyle::PE_IndicatorHeaderArrow, &arrow, painter, this);
    }
    option.rect = style()->subElementRect(QStyle::SE_HeaderLabel, &option, this);
    style()->drawControl(QStyle::CE_HeaderLabel, &option, painter, this);
    painter->restore();
}

void compactForm(QFormLayout &form)
{
    auto *host = form.parentWidget();
    if (!host) return;
    const int gap = spacing(*host);
    form.setContentsMargins(4*gap,4*gap,4*gap,4*gap);
    form.setHorizontalSpacing(3*gap);
    form.setVerticalSpacing(2*gap);
    form.setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
    form.setLabelAlignment(Qt::AlignLeading|Qt::AlignVCenter);
    for (auto *field : host->findChildren<QLineEdit*>())
        if (!qobject_cast<QAbstractSpinBox*>(field->parentWidget()))
            field->setMinimumHeight(field->fontMetrics().height()+14);
    for (auto *box : host->findChildren<QDialogButtonBox*>())
        if (auto *save = box->button(QDialogButtonBox::Save))
            save->setProperty("smallthingzPrimary",true);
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

void IconButton::setSymbol(const QString &name, QStyle::StandardPixmap fallback)
{
    name_ = name;
    fallback_ = fallback;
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
