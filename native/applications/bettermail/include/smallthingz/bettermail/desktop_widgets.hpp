#pragma once
#include <QtWidgets>
#include <QBuffer>
#include <QFile>
#include <QImageReader>
#include <QTextBoundaryFinder>
#include <QTextLayout>
#include <iterator>
#include "list_presentation.hpp"
#include "reader_colors.hpp"

namespace smallthingz::bettermail {
// Keep a readable foreground even when the desktop accent expects different ink.
inline void selectMessagePalette(QPalette &palette, bool cursor) {
    const auto base = palette.base().color();
    const auto accent = palette.highlight().color();
    const auto text = palette.text().color();
    auto contrast = [](QColor a, QColor b) {
        auto x = MailReaderColors::luminance(a) + .05, y = MailReaderColors::luminance(b) + .05;
        return qMax(x,y) / qMin(x,y);
    };
    if (cursor && accent.alpha() == 255 && contrast(accent, palette.highlightedText().color()) >= 4.8) return;
    const auto weight = cursor ? 40 : 20;
    auto mix = [weight](int a, int b) { return (a * (100 - weight) + b * weight) / 100; };
    const QColor fill(mix(base.red(), accent.red()), mix(base.green(), accent.green()), mix(base.blue(), accent.blue()));
    const QColor fallback = MailReaderColors::luminance(fill) > .179 ? Qt::black : Qt::white;
    palette.setColor(QPalette::Highlight, fill);
    palette.setColor(QPalette::HighlightedText, contrast(fill, text) >= 4.8 ? text : fallback);
}

struct AvatarTone { QRgb fill, ink; };
inline AvatarTone avatarTone(const QString &key) {
    // Match NativeMailDrawer's Kotlin String.hashCode over normalized UTF-16.
    static constexpr AvatarTone tones[] = {
        {0xffD4E6FF, 0xff204E82},
        {0xffD0EFEA, 0xff145A53},
        {0xffFBE2CB, 0xff7C421C},
        {0xffE6DEFA, 0xff513B82},
        {0xffF9DCE5, 0xff80314F},
        {0xffD9EDD1, 0xff335F2A},
        {0xffF7E9BE, 0xff675011},
        {0xffD3EDF9, 0xff1B546D},
        {0xffF3DEF7, 0xff6B3872},
        {0xffFADDD6, 0xff843E30},
        {0xffE4E6FB, 0xff3D4682},
        {0xffDCE9DF, 0xff345942},
    };
    quint32 hash = 0;
    for (QChar c : key) hash = 31u * hash + c.unicode();
    return tones[(hash & 0x7fffffffu) % std::size(tones)];
}

// Keep selection, hover and focus painting in the active desktop style.
template <class Settings>
class MessageRow final : public QStyledItemDelegate {
    const Settings &settings;
    template<class Draw>
    int previewLines(const QString &text, const QFont &font, int width, Draw draw) const {
        if (text.isEmpty() || width <= 0) return 0;
        const auto snippet = text.simplified();
        if (snippet.isEmpty()) return 0;
        QTextLayout body(snippet, font);
        QTextOption wrap;
        wrap.setWrapMode(QTextOption::WrapAtWordBoundaryOrAnywhere);
        body.setTextOption(wrap);
        body.beginLayout();
        int count = 0;
        const int limit = settings.messageLines();
        while (count < limit) {
            auto part = body.createLine();
            if (!part.isValid()) break;
            part.setLineWidth(width);
            draw(count, snippet, part.textStart(), count + 1 == limit ? -1 : part.textLength());
            ++count;
        }
        body.endLayout();
        return count;
    }
public:
    MessageRow(QObject *parent, const Settings &prefs) : QStyledItemDelegate(parent), settings(prefs) {}
    QRect avatarRect(QRect content, int h, Qt::LayoutDirection direction) const {
        const int inset = qMax(3, h / 3);
        if (!settings.avatars() || content.width() - 2 * inset < 7 * h) return {};
        return QStyle::visualRect(direction, content,
            QRect(content.left() + inset, content.top() + qMax(2, h / 5), 2 * h, 2 * h));
    }
    QSize sizeHint(const QStyleOptionViewItem &o, const QModelIndex &index) const override {
        return sizeForWidth(o, index, o.rect.width());
    }
    QSize sizeForWidth(const QStyleOptionViewItem &o, const QModelIndex &index, int width) const {
        const int h = o.fontMetrics.lineSpacing();
        const bool portrait = !avatarRect(QRect(0, 0, width, 2*h), h, o.direction).isEmpty();
        const int available = width - 2 * qMax(3, h / 3) - (portrait ? 3*h : 0);
        const int lines = previewLines(index.data(MailListPresentation::PreviewRole).toString(),
            o.font, available, [](int, const QString &, int, int) {});
        return {0, (2 + lines) * (h + 1) + 2 * qMax(2, h / 5)};
    }
    void paint(QPainter *p, const QStyleOptionViewItem &option, const QModelIndex &index) const override {
        paintWithTrailing(p, option, index, 0);
    }
    void paintWithTrailing(QPainter *p, const QStyleOptionViewItem &option, const QModelIndex &index,
                           int trailing, bool checked = false) const {
        auto o = option;
        initStyleOption(&o, index);
        const auto sender = index.data(MailListPresentation::SenderRole).toString();
        const auto subject = index.data(MailListPresentation::SubjectRole).toString();
        const auto stamp = index.data(MailListPresentation::StampRole).toString();
        const auto preview = index.data(MailListPresentation::PreviewRole).toString();
        o.text.clear();
        o.widget->style()->drawControl(QStyle::CE_ItemViewItem, &o, p, o.widget);
        p->save();
        o.rect = QStyle::visualRect(o.direction, o.rect, o.rect.adjusted(0, 0, -trailing, 0));
        p->setClipRect(o.rect, Qt::IntersectClip);
        const int h = option.fontMetrics.lineSpacing();
        const int inset = qMax(3, h / 3), vertical = qMax(2, h / 5);
        auto area = o.rect.adjusted(inset, vertical, -inset, -vertical);
        const bool selected = o.state & QStyle::State_Selected;
        const auto ink = o.palette.color(selected ? QPalette::HighlightedText : QPalette::Text);
        const auto muted = o.palette.color(selected ? QPalette::HighlightedText : QPalette::PlaceholderText);
        auto visual = [&](QRect r) { return QStyle::visualRect(o.direction, o.rect, r); };
        p->setFont(o.font);
        if (const auto avatar = avatarRect(o.rect, h, o.direction); !avatar.isEmpty()) {
            if (!checked) {
                const auto address = index.data(MailListPresentation::AddressRole).toString();
                const auto tone = avatarTone((address.isEmpty() ? sender : address).trimmed().toLower());
                p->setRenderHint(QPainter::Antialiasing);
                p->setPen(Qt::NoPen);
                p->setBrush(QColor::fromRgb(tone.fill));
                p->drawEllipse(avatar);
                p->setPen(QColor::fromRgb(tone.ink));
                QTextBoundaryFinder letters(QTextBoundaryFinder::Grapheme, sender);
                p->drawText(avatar, Qt::AlignCenter, sender.left(letters.toNextBoundary()).toUpper());
            }
            area.adjust(3*h, 0, 0, 0);
        }
        auto line = [&](QRect box, QString text, QColor color) {
            p->setPen(color);
            p->drawText(visual(box), Qt::AlignVCenter | Qt::AlignLeading,
                        p->fontMetrics().elidedText(text, Qt::ElideRight, box.width()));
        };
        auto row = [&](int n) { return QRect(area.left(), area.top()+n*(h+1), area.width(), h+1); };
        const int dateShare = settings.dateMode() == MailListPresentation::DateMode::Contextual ? 3 : 2;
        const int space = stamp.isEmpty() ? 0 : qMax(0, qMin(area.width()/dateShare, option.fontMetrics.horizontalAdvance(stamp)+2));
        line(row(0).adjusted(0, 0, -(space ? space + h/2 : 0), 0), sender, ink);
        p->setFont(option.font);
        if (space) line(row(0).adjusted(area.width()-space, 0, 0, 0), stamp, muted);
        p->setFont(o.font);
        line(row(1), subject, ink);
        p->setFont(option.font);
        auto color = ink;
        if (!selected) color.setAlphaF(.75);
        previewLines(preview, option.font, area.width(), [&](int i, const QString &snippet, int start, int length) {
            line(row(2 + i), snippet.mid(start, length).trimmed(), color);
        });
        p->restore();
    }
};

class MailSplitter final : public QSplitter {
    class Handle final : public QSplitterHandle {
    public:
        explicit Handle(QSplitter *owner) : QSplitterHandle(Qt::Horizontal, owner) {
            setFocusPolicy(Qt::StrongFocus);
            setAccessibleName(tr("Resize pane"));
            setToolTip(tr("Resize with Left or Right"));
        }
        void keyPressEvent(QKeyEvent *event) override {
            if (event->key() != Qt::Key_Left && event->key() != Qt::Key_Right)
                return QSplitterHandle::keyPressEvent(event);
            int step = fontMetrics().height();
            moveSplitter(x() + (event->key() == Qt::Key_Right ? step : -step));
        }
    };
    QSplitterHandle *createHandle() override { return new Handle(this); }
};

// Render the same envelope as the launcher, including on desktops without KDE SVG recoloring.
class MailLogo final : public QLabel {
public:
    MailLogo() { updateIcon(); }
protected:
    void changeEvent(QEvent *event) override {
        QLabel::changeEvent(event);
        if (event->type() == QEvent::PaletteChange || event->type() == QEvent::FontChange)
            updateIcon();
    }
private:
    void updateIcon() {
        QFile source(":/launcher.svg");
        auto svg = source.open(QIODevice::ReadOnly) ? source.readAll() : QByteArray{};
        svg.replace("class=\"ColorScheme-Background\" fill=\"currentColor\"", "fill=\"" + palette().window().color().name().toLatin1() + "\"")
           .replace("class=\"ColorScheme-Highlight\" fill=\"currentColor\"", "fill=\"" + palette().highlight().color().name().toLatin1() + "\"")
           .replace("class=\"ColorScheme-Text\" fill=\"currentColor\"", "fill=\"" + palette().windowText().color().name().toLatin1() + "\"");
        QBuffer buffer(&svg);
        buffer.open(QIODevice::ReadOnly);
        QImageReader reader(&buffer, "svg");
        reader.setScaledSize(QSize(512, 512));
        auto image = reader.read();
        QIcon icon;
        if (image.isNull()) icon = QIcon::fromTheme("mail-client");
        else for (int size : {16, 24, 32, 48, 64, 128, 256, 512})
            icon.addPixmap(QPixmap::fromImage(image.scaled(size, size, Qt::KeepAspectRatio, Qt::SmoothTransformation)));
        QApplication::setWindowIcon(icon);
        const int side = 4 * fontMetrics().height();
        setPixmap(icon.pixmap(QSize(side, side), devicePixelRatioF()));
    }
};

inline QIcon accountAvatar(const QString &email) {
    const auto key = email.trimmed().toLower();
    const auto tone = avatarTone(key);
    QTextBoundaryFinder letters(QTextBoundaryFinder::Grapheme, key);
    letters.toNextBoundary();
    const auto initials = key.left(letters.toNextBoundary()).toUpper();
    QPixmap pixmap(96, 96);
    pixmap.fill(Qt::transparent);
    QPainter painter(&pixmap);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(QPen(QColor::fromRgba((tone.ink & 0xffffffu) | 0x28000000u), 3));
    painter.setBrush(QColor::fromRgb(tone.fill));
    painter.drawEllipse(QRectF(1.5, 1.5, 93, 93));
    auto font = QApplication::font();
    font.setPixelSize(38);
    font.setWeight(QFont::Medium);
    painter.setFont(font);
    painter.setPen(QColor::fromRgb(tone.ink));
    painter.drawText(pixmap.rect(), Qt::AlignCenter, initials);
    painter.end();
    return QIcon(pixmap);
}

}
