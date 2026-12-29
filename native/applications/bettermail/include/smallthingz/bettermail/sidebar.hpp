#pragma once
#include <QtWidgets>
#include "settings_icon.hpp"

namespace smallthingz::bettermail {
inline int sidebarHeight(const QFontMetrics &metrics) { return qMax(36, metrics.height() * 5 / 2); }

// Keep the icon column fixed as labels appear and disappear.
inline void paintSidebarItem(QPainter &p, const QRect &rect, const QPalette &palette,
                             const QIcon &icon, const QString &label, bool active, bool hover,
                             bool focus, bool picker = false) {
    p.save();
    p.setRenderHint(QPainter::Antialiasing);
    const auto visual = [&](QRect r) { return QStyle::visualRect(p.layoutDirection(), rect, r); };
    const int size = rect.height() * 4 / 7;
    const int center = 2 * p.fontMetrics().height() - 4;
    const int margin = center - size / 2;
    auto area = rect.adjusted(1, 1, -1, -1);
    if (label.isEmpty()) {
        area.setLeft(rect.left() + center - area.height()/2);
        area.setWidth(area.height());
    }
    const auto accent = palette.highlight().color();
    auto tint = active || hover ? accent : palette.text().color();
    tint.setAlpha(active ? 47 : hover ? 26 : picker ? 15 : 0);
    p.setBrush(tint);
    p.setPen(focus ? QPen(accent, 1.5) : Qt::NoPen);
    p.drawRoundedRect(visual(area), 7, 7);
    if (active && !label.isEmpty()) {
        p.setPen(Qt::NoPen);
        p.setBrush(accent);
        p.drawRoundedRect(visual(area.adjusted(2, 8, 5 - area.width(), -8)), 1.5, 1.5);
    }
    const auto box = QRect(rect.left() + margin, rect.top() + (rect.height() - size) / 2, size, size);
    icon.paint(&p, visual(box), Qt::AlignCenter, palette.currentColorGroup() == QPalette::Disabled ?
        QIcon::Disabled : QIcon::Normal);
    if (!label.isEmpty()) {
        auto font = p.font();
        if (active || picker) font.setWeight(QFont::DemiBold);
        p.setFont(font);
        const auto text = rect.adjusted(margin + size + 9, 0, picker ? -26 : -9, 0);
        p.setPen(palette.color(QPalette::Text));
        p.drawText(visual(text), Qt::AlignLeading | Qt::AlignVCenter,
                   p.fontMetrics().elidedText(label, Qt::ElideRight, text.width()));
        if (picker) {
            p.translate(visual(rect.adjusted(rect.width() - 24, 0, -6, 0)).center());
            p.setPen(QPen(palette.text(), 1.6, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin));
            p.drawPolyline(QPolygon{{-4,2},{0,-2},{4,2}});
        }
    }
    p.restore();
}

class SidebarRow final : public QStyledItemDelegate {
public:
    using QStyledItemDelegate::QStyledItemDelegate;
    bool iconsOnly = false;
    QSize sizeHint(const QStyleOptionViewItem &o, const QModelIndex &) const override {
        return {1, sidebarHeight(o.fontMetrics)};
    }
    void paint(QPainter *p, const QStyleOptionViewItem &o, const QModelIndex &index) const override {
        paintSidebarItem(*p, o.rect, o.palette, qvariant_cast<QIcon>(index.data(Qt::DecorationRole)),
            iconsOnly ? QString() : index.data().toString(), o.state & QStyle::State_Selected,
            o.state & QStyle::State_MouseOver, o.state & QStyle::State_KeyboardFocusChange && o.state & QStyle::State_HasFocus);
    }
};

class SidebarButton final : public QToolButton {
    void paintEvent(QPaintEvent *) override {
        QPainter p(this);
        paintSidebarItem(p, rect(), palette(), icon(), toolButtonStyle() == Qt::ToolButtonIconOnly ? QString() : text(),
                         isDown(), underMouse(), hasFocus());
    }
};

class AccountPicker final : public QComboBox {
    // Keep the command outside the roster so it never becomes the current account.
    class AccountList final : public QListView {
        void resizeEvent(QResizeEvent *event) override {
            QListView::resizeEvent(event);
            if (add) add->setGeometry(0, height()-add->height(), width(), add->height());
        }
    public:
        QPushButton *add = nullptr;
        void installFooter() {
            add = new QPushButton(settingsIcon(SettingsGlyph::Add), tr("Add account"), this);
            add->setObjectName("addAccountFooter");
            add->setFixedHeight(sidebarHeight(fontMetrics()));
            setViewportMargins(0, 0, 0, add->height());
            setMinimumHeight(2 * add->height());
        }
    };
    AccountList *popup = new AccountList;
    bool eventFilter(QObject *target, QEvent *event) override {
        if (event->type() == QEvent::KeyPress && popup->add) {
            const auto key = static_cast<QKeyEvent *>(event)->key();
            if (target == popup && (key == Qt::Key_Tab ||
                (key == Qt::Key_Down && popup->currentIndex().row() == count()-1))) {
                popup->add->setFocus();
                return true;
            }
            if (target == popup->add) {
                if (key == Qt::Key_Return || key == Qt::Key_Enter) popup->add->click();
                else if (key == Qt::Key_Escape) hidePopup();
                else if (key == Qt::Key_Up || key == Qt::Key_Backtab) popup->setFocus();
                else return false;
                return true;
            }
        }
        return QComboBox::eventFilter(target, event);
    }
public:
    void addAccountCommand(QAction *action) {
        popup->installFooter();
        popup->installEventFilter(this);
        popup->add->installEventFilter(this);
        connect(popup->add, &QPushButton::clicked, this, [this, action] {
            hidePopup();
            QTimer::singleShot(0, action, &QAction::trigger);
        });
    }
    bool iconsOnly = false;
    AccountPicker() {
        popup->setFrameShape(QFrame::NoFrame);
        popup->setVerticalScrollMode(QAbstractItemView::ScrollPerPixel);
        popup->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
        setView(popup);
        setItemDelegate(new SidebarRow(popup));
    }
    void paintEvent(QPaintEvent *) override {
        QPainter p(this);
        paintSidebarItem(p, rect(), palette(), itemIcon(currentIndex()), iconsOnly ? QString() : currentText(),
                         false, underMouse(), hasFocus(), true);
    }
};
}
