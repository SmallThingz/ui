#pragma once
#include <QPainter>
#include <QToolTip>

namespace smallthingz {
inline void drawSwipePreview(QPainter &p,QPointF tip,QSize area,const QString &word) {
    if(word.isEmpty())return;
    p.save();
    auto f=p.font();f.setPixelSize(17);f.setWeight(QFont::Medium);p.setFont(f);
    auto pal=QToolTip::palette();
    int w=qMin(area.width(),p.fontMetrics().horizontalAdvance(word)+24);
    QRect box(qBound(0,qRound(tip.x())-w/2,area.width()-w),qBound(0,qRound(tip.y())-60,area.height()-34),w,34);
    p.setBrush(pal.toolTipBase());p.setPen(pal.mid().color());p.drawRoundedRect(box,6,6);
    p.setPen(pal.toolTipText().color());
    p.drawText(box,Qt::AlignCenter,p.fontMetrics().elidedText(word,Qt::ElideRight,w-10));
    p.restore();
}
}
