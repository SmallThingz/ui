#pragma once
#include <QtWidgets>
#include <smallthingz/surface_palette.hpp>
#include <smallthingz/widgets.hpp>

namespace mydl {
using namespace smallthingz;
using ChromePalette::mix;
enum Column { File, Progress, Bytes, Rate, Controls };
enum Status { All, Active, Paused, Finished, Failed };
enum Role { Kind = Qt::UserRole + 1, Percent };

struct Colors {
  QColor canvas, panel, ink, soft, field, accent, primary, green, gold, red,
      lilac;
  explicit Colors(const QPalette &p) {
    bool dark = p.base().color().lightness() < 128;
    canvas = dark ? "#14171e" : "#ffffff";
    panel = dark ? "#1c202a" : "#f3f5fa";
    ink = dark ? "#f0f3fc" : "#17203a";
    soft = dark ? "#a1aabc" : "#5d6982";
    field = mix(canvas, ink, dark ? .073 : .055);
    accent = dark ? "#86b4ff" : "#295ec3";
    primary = dark ? "#91bcff" : "#285bc0";
    green = dark ? "#62d7ae" : "#057756";
    gold = dark ? "#f3ba70" : "#955606";
    red = dark ? "#ff878c" : "#bc354c";
    lilac = dark ? "#bda1ff" : "#7843be";
  }
  QColor status(int s) const {
    return s == Paused     ? gold
           : s == Finished ? green
           : s == Failed   ? red
                           : accent;
  }
};

inline QFont type(QFont f, int size, QFont::Weight weight = QFont::Normal) {
  f.setPixelSize(size);
  f.setWeight(weight);
  return f;
}

enum Glyph {
  Library,
  Arrow,
  Halt,
  Check,
  Alert,
  Add,
  Folder,
  Torrent,
  Search,
  Close,
  Play,
  Retry,
  Sort,
  Broom,
  Box,
  Disc,
  Audio,
  Film,
  Page,
  Photo,
  Clipboard,
  More,
  Settings,
  Link
};
inline QPixmap symbol(Glyph id, QColor color) {
  static const char *paths[] = {
      "M4 3h16v18H4z M8 8h8M8 12h8M8 16h4",
      "M12 3v13m-6-6 6 6 6-6M4 17v4h16v-4",
      "M9 6v12m6-12v12M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0",
      "M7.5 12l3 3 6-6M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0",
      "M12 9v4m0 3v.1M10.3 4a2 2 0 0 1 3.4 0l8 14a2 2 0 0 1-1.7 3H4a2 2 0 0 "
      "1-1.7-3Z",
      "M12 4v16M4 12h16",
      "M2 7q0-2 2-2h5l2 2h9q2 0 2 2v9q0 2-2 2H4q-2 0-2-2z M2 10h20",
      "M5 2h9l5 5v15H5zM14 2v6h5M12 10v8m-3-3 3 3 3-3",
      "M17.5 10.5a7 7 0 1 1-14 0 7 7 0 1 1 14 0M16 16l5 5",
      "M5 5l14 14M19 5 5 19",
      "M7 4l13 8-13 8z",
      "M20 10a8.4 8.4 0 1 0-.8 7M20 4v6h-6",
      "M4 6h16M4 12h11M4 18h6",
      "M21 3l-8 8M12 8l5 5-5 8H3l-1-1 2-8zM8 11l6 6M6 21l2-4",
      "M3 7l9-5 9 5v10l-9 5-9-5zM3 7l9 5 9-5M12 12v10M7.5 4.5l9 5",
      "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M15 12a3 3 0 1 1-6 0 3 3 0 1 1 "
      "6 0M6 12q0-4 4-5",
      "M9 17V6l11-3v12M9 17a3.3 3.3 0 1 1-6.6 0 3.3 3.3 0 1 1 6.6 0M20 15a3.3 "
      "3.3 0 1 1-6.6 0 3.3 3.3 0 1 1 6.6 0",
      "M2 5h20v14H2zM10 9l5 3-5 3z",
      "M5 2h9l5 5v15H5zM14 2v6h5M9 12h6M9 16h4",
      "M3 4h18v16H3zM3 16l6-6 5 5 3-3 4 4",
      "M8 5H5v16h14V5h-3M8 3h8v4H8zM9 14l2 2 4-4",
      "M4 11h1v1H4zM12 11h1v1h-1zM20 11h1v1h-1z",
      "M10 2h4l.7 2.8 2.3 1.3 2.8-.8 2 3.4-2.1 2v2.6l2.1 2-2 3.4-2.8-.8-2.3 "
      "1.3L14 22h-4l-.7-2.8L7 17.9l-2.8.8-2-3.4 2.1-2v-2.6l-2.1-2 2-3.4 2.8.8 "
      "2.3-1.3z M15.5 12a3.5 3.5 0 1 1-7 0 3.5 3.5 0 1 1 7 0",
      "M10 13a5 5 0 0 1 0-7l2.5-2.5a5 5 0 0 1 7 7L17 13 M14 11a5 5 0 0 1 0 "
      "7l-2.5 2.5a5 5 0 0 1-7-7L7 11"};
  QString key = "mydl" + QString::number(id) + color.name();
  QPixmap pix;
  if (!QPixmapCache::find(key, &pix)) {
    auto svg = QString("<svg xmlns='http://www.w3.org/2000/svg' width='72' "
                       "height='72' viewBox='0 0 24 24'><path fill='none' "
                       "stroke='%1' stroke-width='1.85' stroke-linecap='round' "
                       "stroke-linejoin='round' d='%2'/></svg>")
                   .arg(color.name(), paths[id]);
    pix.loadFromData(svg.toUtf8(), "SVG");
    QPixmapCache::insert(key, pix);
  }
  return pix;
}
inline void glyph(QPainter &p, QRect rect, Glyph id, QColor color) {
  p.setRenderHint(QPainter::SmoothPixmapTransform);
  p.drawPixmap(rect, symbol(id, color));
}

class Button final : public IconButton {
public:
  Glyph shape;
  bool primary = false;
  Button(QString name, Glyph id, bool label = false, bool highlight = false)
      : IconButton(name, "", QStyle::SP_FileIcon), shape(id),
        primary(highlight) {
    if (label)
      setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
    setCursor(Qt::PointingHandCursor);
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
  }
  QSize sizeHint() const override {
    return toolButtonStyle() == Qt::ToolButtonIconOnly
               ? QSize(36, 36)
               : QSize(fontMetrics().horizontalAdvance(text()) + 58, 40);
  }
  QIcon image() const { return QIcon(symbol(shape, Colors(palette()).ink)); }

protected:
  void paintEvent(QPaintEvent *) override {
    Colors c(palette());
    QPainter p(this);
    p.setRenderHint(QPainter::Antialiasing);
    bool label = toolButtonStyle() != Qt::ToolButtonIconOnly;
    auto fg = primary                 ? c.canvas
              : isChecked()           ? c.accent
              : underMouse() || label ? c.ink
                                      : c.soft;
    auto bg = primary       ? c.primary
              : isChecked() ? mix(c.canvas, c.accent, .16)
                            : c.field;
    if (!isEnabled())
      p.setOpacity(.38);
    p.setPen(hasFocus() && testAttribute(Qt::WA_KeyboardFocusChange)
                 ? QPen(c.accent, 2)
                 : QPen(Qt::NoPen));
    p.setBrush(primary || label || isChecked() || underMouse()
                   ? mix(bg, fg,
                         isDown()       ? .2
                         : underMouse() ? .09
                                        : 0)
                   : QColor(Qt::transparent));
    p.drawRoundedRect(rect().adjusted(1, 1, -1, -1), 9, 9);
    glyph(p, {label ? 15 : (width() - 18) / 2, (height() - 18) / 2, 18, 18},
          shape, fg);
    if (label) {
      p.setPen(fg);
      p.setFont(type(font(), 14, QFont::DemiBold));
      p.drawText(rect().adjusted(40, 0, -6, 0),
                 Qt::AlignLeft | Qt::AlignVCenter, text());
    }
  }
};

class Category final : public QAbstractButton {
public:
  int index, count = 0;
  Category(int i, QString title) : index(i) {
    setText(title);
    setCheckable(true);
    setAutoExclusive(true);
    setCursor(Qt::PointingHandCursor);
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
  }
  QSize sizeHint() const override { return {180, 44}; }

protected:
  void paintEvent(QPaintEvent *) override {
    Colors c(palette());
    QPainter p(this);
    p.setRenderHint(QPainter::Antialiasing);
    p.setPen(Qt::NoPen);
    if (isChecked() || underMouse() || hasFocus()) {
      p.setBrush(isChecked() ? mix(c.panel, c.accent, .16)
                             : mix(c.panel, c.ink, .06));
      p.drawRoundedRect(rect(), 10, 10);
    }
    glyph(p, {14, 12, 20, 20}, Glyph(index), c.status(index));
    p.setPen(isChecked() ? c.accent : c.ink);
    p.setFont(type(font(), 14, isChecked() ? QFont::DemiBold : QFont::Medium));
    p.drawText(rect().adjusted(46, 0, -34, 0), Qt::AlignVCenter | Qt::AlignLeft,
               text());
    if (count) {
      p.setFont(type(font(), 13, QFont::Medium));
      p.setPen(isChecked() ? c.accent : c.soft);
      p.drawText(rect().adjusted(0, 0, -14, 0),
                 Qt::AlignRight | Qt::AlignVCenter, QString::number(count));
    }
  }
};

class Header final : public QHeaderView {
public:
  Header(QWidget *w) : QHeaderView(Qt::Horizontal, w) { setFixedHeight(42); }

protected:
  void paintSection(QPainter *p, const QRect &r, int i) const override {
    Colors c(palette());
    p->save();
    p->fillRect(r, c.canvas);
    p->setPen(c.soft);
    p->setFont(type(font(), 13, QFont::DemiBold));
    p->drawText(r.adjusted(i == File ? 10 : 0, 0, 0, 0),
                Qt::AlignVCenter | Qt::AlignLeft,
                model()->headerData(i, Qt::Horizontal).toString());
    p->setPen(mix(c.canvas, c.ink, .12));
    p->drawLine(r.bottomLeft(), r.bottomRight());
    p->restore();
  }
};

class Row final : public QStyledItemDelegate {
public:
  using QStyledItemDelegate::QStyledItemDelegate;
  QSize sizeHint(const QStyleOptionViewItem &,
                 const QModelIndex &) const override {
    return {1, 78};
  }
  void paint(QPainter *p, const QStyleOptionViewItem &o,
             const QModelIndex &idx) const override {
    Colors c(o.palette);
    p->save();
    p->setRenderHint(QPainter::Antialiasing);
    auto r = o.rect;
    auto bg = o.state & QStyle::State_Selected    ? mix(c.canvas, c.accent, .14)
              : o.state & QStyle::State_MouseOver ? mix(c.canvas, c.ink, .045)
                                                  : c.canvas;
    p->fillRect(r, bg);
    p->fillRect(QRect(r.left(), r.bottom(), r.width(), 1),
                mix(c.canvas, c.ink, .073));
    int mid = r.center().y();
    auto line = [&](QString s, QColor fg, int y, int px = 14,
                    QFont::Weight weight = QFont::DemiBold) {
      p->setPen(fg);
      p->setFont(type(o.font, px, weight));
      p->drawText(QRect(r.left(), mid + y - 12, r.width() - 10, 24),
                  Qt::AlignVCenter | Qt::AlignLeft,
                  p->fontMetrics().elidedText(s,
                                              idx.column() == File && px == 15
                                                  ? Qt::ElideMiddle
                                                  : Qt::ElideRight,
                                              r.width() - 10));
    };
    auto main = idx.data().toString(),
         sub = idx.data(SummaryDelegate::Subtitle).toString();
    if (idx.column() == Progress) {
      int status = idx.data(Kind).toInt();
      int pc = idx.data(Percent).toInt();
      auto fg = c.status(status);
      if ((status == Active || status == Paused) && pc >= 0) {
        r.adjust(0, 0, -28, 0);
        if (r.width() < 132 && main == "Downloading")
          main = "Active";
        line(main, fg, -9, 13);
        p->drawText(r.adjusted(0, -18, 0, 0), Qt::AlignRight | Qt::AlignVCenter,
                    QString::number(pc) + "%");
        p->setPen(Qt::NoPen);
        p->setBrush(mix(bg, fg, .2));
        QRectF track(r.left(), mid + 8, r.width(), 5);
        p->drawRoundedRect(track, 2.5, 2.5);
        track.setWidth(track.width() * pc / 100);
        p->setBrush(fg);
        p->drawRoundedRect(track, 2.5, 2.5);
      } else {
        glyph(*p, {r.left(), mid - 9, 18, 18}, Glyph(status), fg);
        r.adjust(26, 0, 0, 0);
        line(main, fg, sub.isEmpty() ? 0 : -10, 13);
        if (!sub.isEmpty())
          line(sub, c.soft, 11, 13, QFont::Normal);
      }
    } else if (idx.column() != Controls) {
      if (idx.column() == File) {
        Glyph id = Glyph(idx.data(Kind).toInt());
        auto fg = id == Box     ? c.gold
                  : id == Disc  ? c.accent
                  : id == Audio ? c.lilac
                  : id == Film  ? c.green
                  : id == Photo ? c.accent
                                : c.red;
        p->setPen(Qt::NoPen);
        p->setBrush(mix(bg, fg, .13));
        p->drawRoundedRect(QRect(r.left() + 8, mid - 20, 40, 40), 11, 11);
        glyph(*p, {r.left() + 17, mid - 11, 22, 22}, id, fg);
        r.adjust(62, 0, -8, 0);
      }
      line(main, c.ink, sub.isEmpty() ? 0 : -10,
           idx.column() == File ? 15 : 14);
      if (!sub.isEmpty())
        line(sub, c.soft, 11, 13, QFont::Normal);
    }
    p->restore();
  }
};
} // namespace mydl
