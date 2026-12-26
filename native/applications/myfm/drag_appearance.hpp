#pragma once
#include <QtWidgets>
#include <cmath>
#include <utility>

// One bounded transparent drag icon, not a view screenshot, thumbnail,
// per-item image cache or another transport. QDrag owns the returned pixmap.
namespace MyfmDragAppearance {
inline QIcon representative(const QAbstractItemView&view,const QModelIndex&pressed) {
    QIcon icon;
    if(pressed.isValid()&&pressed.model()==view.model())
        icon=qvariant_cast<QIcon>(pressed.siblingAtColumn(0).data(Qt::DecorationRole));
    if(icon.isNull())icon=view.style()->standardIcon(QStyle::SP_FileIcon,nullptr,&view);
    return icon;
}
inline QString badgeText(qsizetype count) {
    if(count<=1)return {};
    return count<=999?QString::number(qlonglong(count)):QStringLiteral("999+");
}
struct Visual { QPixmap pixmap; QPoint hotspot; };
inline Visual render(const QIcon&icon,const QPalette&palette,QFont font,int requested,qreal dpr,qsizetype itemCount) {
    const int edge=qBound(32,requested,64), canvas=edge+8;
    // Honor fractional scale while bounding a pathological platform value.
    const qreal scale=std::isfinite(dpr)?qBound(qreal(.5),dpr,qreal(4)):qreal(1);
    QPixmap pixmap(int(std::ceil(canvas*scale)),int(std::ceil(canvas*scale)));
    pixmap.setDevicePixelRatio(scale);pixmap.fill(Qt::transparent);
    QPainter painter(&pixmap);
    painter.setRenderHint(QPainter::Antialiasing);
    const QRect item(2,2,edge,edge);
    if(!icon.isNull())icon.paint(&painter,item,Qt::AlignCenter,QIcon::Normal,QIcon::Off);
    // A platform theme can provide no icon at all. Keep a visible vector
    // page as the last fallback; no file decode or screen capture.
    else {
        const qreal unit=edge/32.0;
        QPainterPath page;page.moveTo(2+7*unit,2+3*unit);page.lineTo(2+20*unit,2+3*unit);
        page.lineTo(2+25*unit,2+8*unit);page.lineTo(2+25*unit,2+29*unit);
        page.lineTo(2+7*unit,2+29*unit);page.closeSubpath();
        painter.setPen(QPen(palette.color(QPalette::Text),qMax(qreal(1),unit)));
        painter.setBrush(palette.color(QPalette::Base));painter.drawPath(page);
        painter.drawLine(QPointF(2+20*unit,2+3*unit),QPointF(2+20*unit,2+8*unit));
        painter.drawLine(QPointF(2+20*unit,2+8*unit),QPointF(2+25*unit,2+8*unit));
    }
    const auto text=badgeText(itemCount);
    if(!text.isEmpty()) {
        font.setPixelSize(11);font.setBold(true);painter.setFont(font);
        const int width=qMin(canvas-4,qMax(18,painter.fontMetrics().horizontalAdvance(text)+8));
        const QRect badge(canvas-width-2,canvas-17,width,15);
        painter.setRenderHint(QPainter::Antialiasing,false);
        painter.fillRect(badge,palette.color(QPalette::Highlight));
        painter.setPen(palette.color(QPalette::HighlightedText));
        painter.drawText(badge,Qt::AlignCenter,text);
    }
    painter.end();
    return {std::move(pixmap),QPoint(4,4)}; // DIP, just inside upper-left
}
inline void apply(QDrag&drag,const QAbstractItemView&view,const QIcon&icon,qsizetype itemCount) {
    const int requested=qMax(view.iconSize().width(),view.iconSize().height());
    auto visual=render(icon,view.palette(),view.font(),requested,view.devicePixelRatioF(),itemCount);
    drag.setPixmap(visual.pixmap);drag.setHotSpot(visual.hotspot);
}
} // namespace MyfmDragAppearance
