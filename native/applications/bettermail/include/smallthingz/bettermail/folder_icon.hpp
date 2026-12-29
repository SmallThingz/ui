#pragma once
#include <QtWidgets>

namespace smallthingz::bettermail {
inline void paintStar(QPainter &p, const QRectF &bounds, const QColor &ink, bool filled) {
    p.save();
    p.translate(bounds.center());
    const auto scale = qMin(bounds.width(), bounds.height()) / 24;
    p.scale(scale, scale);
    p.setRenderHint(QPainter::Antialiasing);
    p.setPen(QPen(ink, 1.8, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
    p.setBrush(filled ? QBrush(ink) : Qt::NoBrush);
    static const QPolygonF star{{0,-9.6},{2.9,-3.1},{10,-2.5},{4.6,2.2},{6.2,9},
                                {0,5.4},{-6.2,9},{-4.6,2.2},{-10,-2.5},{-2.9,-3.1}};
    p.drawPolygon(star);
    p.restore();
}

inline void paintFolder(QPainter &p) {
    QPainterPath path;
    path.moveTo(4,4);
    path.lineTo(9,4);
    path.lineTo(12,7);
    path.lineTo(20,7);
    path.quadTo(22,7,22,9);
    path.lineTo(22,18);
    path.quadTo(22,20,20,20);
    path.lineTo(4,20);
    path.quadTo(2,20,2,18);
    path.lineTo(2,6);
    path.quadTo(2,4,4,4);
    p.drawPath(path);
}

inline QIcon folderIcon(QString name, const QPalette &palette) {
    name = name.section('/', -1).trimmed();
    if (name.startsWith("INBOX.", Qt::CaseInsensitive)) name = name.mid(6);
    const auto key = name.toCaseFolded();
    QIcon icon;
    for (auto mode : {QIcon::Normal, QIcon::Selected}) {
        QPixmap image(48, 48);
        image.fill(Qt::transparent);
        QPainter p(&image);
        p.setWindow(0, 0, 24, 24);
        p.setRenderHint(QPainter::Antialiasing);
        const auto ink = palette.color(mode == QIcon::Selected ? QPalette::HighlightedText : QPalette::Text);
        p.setPen(QPen(ink, 1.8, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
        if (key == "inbox" || key == "unified inbox") {
            p.drawPolygon(QPolygon{{2,13},{6,5},{18,5},{22,13},{22,20},{2,20}});
            p.drawPolyline(QPolygon{{2,13},{8,13},{10,16},{14,16},{16,13},{22,13}});
        } else if (key == "sent" || key == "sent mail" || key == "sent items" || key == "sent messages") {
            p.drawPolygon(QPolygon{{2,4},{22,12},{2,20},{5,12}});
            p.drawLine(5,12,13,12);
        } else if (key == "drafts" || key == "draft") {
            p.drawPolygon(QPolygon{{2,9},{12,3},{22,9},{22,20},{2,20}});
            p.drawPolyline(QPolygon{{2,9},{12,15},{22,9}});
        } else if (key == "starred" || key == "flagged" || key == "favorites") {
            paintStar(p, QRectF(0,0,24,24), ink, false);
        } else if (key == "trash" || key == "bin" || key == "deleted items" || key == "deleted messages") {
            p.drawPolyline(QPolygon{{5,6},{6,21},{18,21},{19,6}});
            p.drawLine(3,6,21,6);
            p.drawLine(9,3,15,3);
            p.drawLine(10,10,10,17);
            p.drawLine(14,10,14,17);
        } else if (key == "spam" || key == "junk" || key == "junk email" || key == "junk e-mail") {
            p.drawPolygon(QPolygon{{8,2},{16,2},{22,8},{22,16},{16,22},{8,22},{2,16},{2,8}});
            p.drawLine(12,7,12,13);
            p.drawPoint(12,17);
        } else if (key == "archive" || key == "archives") {
            p.drawPolygon(QPolygon{{3,7},{6,3},{18,3},{21,7},{21,21},{3,21}});
            p.drawLine(3,7,21,7);
            p.drawLine(12,10,12,17);
            p.drawPolyline(QPolygon{{9,14},{12,17},{15,14}});
        } else if (key == "all mail" || key == "all" || key == "unread") {
            p.drawRoundedRect(QRect(2,5,20,14), 2, 2);
            p.drawPolyline(QPolygon{{3,7},{12,13},{21,7}});
        } else if (key == "important" || key == "priority") {
            p.drawPolygon(QPolygon{{3,5},{15,5},{21,12},{15,19},{3,19},{8,12}});
        } else if (key == "snoozed" || key == "scheduled" || key == "later") {
            p.drawEllipse(QPoint(12,12),9,9);
            p.drawPolyline(QPolygon{{12,6},{12,12},{16,14}});
        } else if (key == "outbox") {
            p.drawPolyline(QPolygon{{3,14},{3,20},{21,20},{21,14}});
            p.drawPolyline(QPolygon{{6,9},{12,3},{18,9}});
            p.drawLine(12,3,12,15);
        } else {
            paintFolder(p);
            const auto words = name.split(QRegularExpression("[\\s._-]+"), Qt::SkipEmptyParts);
            const auto letters = words.size() > 1 ? words.first().left(1) + words.last().left(1) : name.left(2);
            auto font = p.font();
            font.setBold(true);
            font.setPixelSize(9);
            p.setFont(font);
            p.drawText(QRect(3,8,18,11), Qt::AlignCenter, letters.toUpper());
        }
        p.end();
        icon.addPixmap(image, mode);
    }
    return icon;
}
}
