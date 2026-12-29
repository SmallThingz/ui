#pragma once
#include "folder_icon.hpp"

namespace smallthingz::bettermail {
enum class SettingsGlyph { Back, Continue, Cancel, Connect, General, Account, Add, Storage, Refresh, Backup, Folder, Inbox };

// Paint at the requested scale, including after a live theme change.
class SettingsIcon final : public QIconEngine {
    SettingsGlyph glyph;
public:
    explicit SettingsIcon(SettingsGlyph glyph) : glyph(glyph) {}
    QIconEngine *clone() const override { return new SettingsIcon(glyph); }
    QPixmap pixmap(const QSize &size, QIcon::Mode mode, QIcon::State state) override {
        QPixmap image(size);
        image.fill(Qt::transparent);
        QPainter painter(&image);
        paint(&painter, image.rect(), mode, state);
        return image;
    }
    void paint(QPainter *p, const QRect &rect, QIcon::Mode mode, QIcon::State) override {
        const auto palette = QApplication::palette();
        const bool primary = mode != QIcon::Disabled && (glyph == SettingsGlyph::Connect || glyph == SettingsGlyph::Continue);
        const auto ink = palette.color(mode == QIcon::Disabled ? QPalette::Disabled : QPalette::Active,
                                       mode == QIcon::Selected ? QPalette::HighlightedText : primary ? QPalette::Base : QPalette::ButtonText);
        p->save();
        p->setRenderHint(QPainter::Antialiasing);
        p->translate(QRectF(rect).center());
        const auto scale = qMin(rect.width(), rect.height()) / 20.;
        p->scale(scale, scale);
        p->setPen(QPen(ink, 1.6, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
        using G = SettingsGlyph;
        switch (glyph) {
        case G::Back:
        case G::Continue:
            if ((glyph == G::Continue) != QApplication::isRightToLeft()) p->scale(-1,1);
            p->drawPolyline(QPolygon{{-1,-6},{-7,0},{-1,6}});
            p->drawLine(-7,0,7,0);
            break;
        case G::Cancel:
            p->drawLine(-5,-5,5,5);
            p->drawLine(-5,5,5,-5);
            break;
        case G::Connect:
            p->drawPolyline(QPolygon{{-7,0},{-2,5},{7,-5}});
            break;
        case G::General: {
            p->drawEllipse(QPointF(),2.8,2.8);
            QPolygonF gear;
            for (int i=0; i<6; ++i) {
                const auto turn = QTransform().rotate(i*60.);
                gear << turn.map(QPointF(-3.3,-5.7)) << turn.map(QPointF(-2,-6.4))
                     << turn.map(QPointF(-1.6,-8.5)) << turn.map(QPointF(1.6,-8.5))
                     << turn.map(QPointF(2,-6.4));
            }
            p->drawPolygon(gear);
            break;
        }
        case G::Account:
        case G::Add:
            if (glyph == G::Add) {
                p->drawLine(3,0,9,0);
                p->drawLine(6,-3,6,3);
                p->translate(-3,0);
            }
            p->drawEllipse(QPoint(0,-4),3,3);
            p->drawArc(QRect(-6,2,12,10),0,180*16);
            break;
        case G::Storage:
            p->drawEllipse(QRect(-7,-8,14,6));
            for (int y : {0,5}) p->drawArc(QRect(-7,y-3,14,6),0,-180*16);
            for (int x : {-7,7}) p->drawLine(x,-5,x,5);
            break;
        case G::Refresh:
            p->drawArc(QRect(-7,-7,14,14),40*16,280*16);
            p->drawPolyline(QPolygon{{1,-4},{6,-4},{6,-9}});
            break;
        case G::Backup:
            p->drawPolyline(QPolygon{{-7,3},{-7,7},{7,7},{7,3}});
            p->drawPolyline(QPolygon{{-4,0},{0,4},{4,0}});
            p->drawLine(0,-8,0,4);
            break;
        case G::Folder:
            p->translate(-10,-10);
            p->scale(20./24,20./24);
            paintFolder(*p);
            break;
        case G::Inbox:
            p->drawPolygon(QPolygon{{-8,1},{-5,-6},{5,-6},{8,1},{8,7},{-8,7}});
            p->drawPolyline(QPolygon{{-8,1},{-3,1},{-2,3},{2,3},{3,1},{8,1}});
            break;
        }
        p->restore();
    }
};
inline QIcon settingsIcon(SettingsGlyph glyph) { return QIcon(new SettingsIcon(glyph)); }
}
