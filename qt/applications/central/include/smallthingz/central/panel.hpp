// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <smallthingz/sharp_style.hpp>
#include <QDeadlineTimer>
#include <QSignalBlocker>
#include <QStyledItemDelegate>
#include <QTimer>
#include <functional>
#include <optional>

namespace smallthingz::central {
// Values are opaque presentation receipts, never credentials or permission.
// Host must validate every dispatched action against its current authenticated
// provider. Serial/owner epoch are monotonic for this panel's whole lifetime.
enum class Intent { StartPair, ReviewUnlink, ConfirmPair, ConfirmUnlink, CancelReview, SetMailSync };
enum class ReviewKind { Pair, Unlink };
struct Owner {
    QString scope;
    quint64 epoch = 0;
    bool operator==(const Owner &o) const { return scope == o.scope && epoch == o.epoch; }
};
struct Device {
    QString id, name, status;
    quint64 revision = 0;
};
struct Review {
    ReviewKind kind = ReviewKind::Pair;
    QString receipt, attempt, deviceId, deviceName, compareCode;
    quint64 deviceRevision = 0;
    QDeadlineTimer expiry;
    bool operator==(const Review &o) const {
        return kind == o.kind && receipt == o.receipt && attempt == o.attempt &&
            deviceId == o.deviceId && deviceRevision == o.deviceRevision &&
            compareCode == o.compareCode && expiry.deadline() == o.expiry.deadline();
    }
};
struct Snapshot {
    quint64 serial = 0;
    bool available = false, busy = false;
    Owner owner;
    quint64 actionRevision = 0;
    bool canPair = false, canUnlink = false, canChangeMail = false;
    QList<Device> devices;
    std::optional<Review> review;
    QString status, mailStatus;
    bool mailEnabled = false;
};
struct Action {
    Intent intent;
    Owner owner;
    quint64 actionRevision;
    QString deviceId, reviewReceipt, attempt;
    quint64 deviceRevision = 0;
    bool mailEnabled = false;
    bool operator!=(const Action &o) const { return !(*this == o); }
    bool operator==(const Action &o) const {
        return intent == o.intent && owner == o.owner && actionRevision == o.actionRevision &&
            deviceId == o.deviceId && reviewReceipt == o.reviewReceipt && attempt == o.attempt &&
            deviceRevision == o.deviceRevision && mailEnabled == o.mailEnabled;
    }
};

// A read-only desktop can display the same authoritative roster without
// presenting disabled mutation controls. The normal interactive mode and
// its receipt/action lifetime remain unchanged.
enum class Presentation { Interactive, ReadOnlyDesktop };

class DeviceRowDelegate final : public QStyledItemDelegate {
public:
    enum { NameRole=Qt::UserRole+2, StatusRole=Qt::UserRole+3 };
    using QStyledItemDelegate::QStyledItemDelegate;
    QSize sizeHint(const QStyleOptionViewItem &o,const QModelIndex &) const override {
        auto bold=o.font;bold.setBold(true);
        return QSize(0,qMax(28,QFontMetrics(bold).height()+QFontMetrics(o.font).height()+10));
    }
    void paint(QPainter *p,const QStyleOptionViewItem &option,const QModelIndex &index) const override {
        QStyleOptionViewItem o(option);initStyleOption(&o,index);
        const auto *style=o.widget?o.widget->style():QApplication::style();
        const bool selected=o.state&QStyle::State_Selected;
        const auto group=o.palette.currentColorGroup();
        const auto base=o.palette.color(group,QPalette::Base);
        const auto ink=o.palette.color(group,selected?QPalette::HighlightedText:QPalette::Text);
        // Native selection/hover/focus, with no custom fixed theme colors.
        QStyleOptionViewItem background(o);
        background.text.clear();background.icon=QIcon();background.showDecorationSelected=true;
        style->drawControl(QStyle::CE_ItemViewItem,&background,p,o.widget);
        const QRect inner=o.rect.adjusted(8,3,-8,-3);
        const int side=qMin(inner.height(),qMax(20,style->pixelMetric(QStyle::PM_SmallIconSize,&o,o.widget)+4));
        const QRect logicalIcon(inner.left(),inner.top()+(inner.height()-side)/2,side,side);
        const QRect textArea(inner.left()+side+8,inner.top(),qMax(0,inner.width()-side-8),inner.height());
        const auto iconRect=QStyle::visualRect(o.direction,inner,logicalIcon);
        const auto nameRect=QStyle::visualRect(o.direction,inner,textArea);
        p->save();p->setClipRect(o.rect);
        auto icon=QIcon::fromTheme(QStringLiteral("computer"));
        if(icon.isNull())icon=style->standardIcon(QStyle::SP_ComputerIcon,&o,o.widget);
        icon.paint(p,iconRect,Qt::AlignCenter,selected?QIcon::Selected:QIcon::Normal);
        QFont title=o.font;title.setBold(true);
        const QFontMetrics titleMetrics(title),detailMetrics(o.font);
        const int textHeight=titleMetrics.height()+detailMetrics.height();
        const int y=nameRect.top()+qMax(0,(nameRect.height()-textHeight)/2);
        const auto align=QStyle::visualAlignment(o.direction,Qt::AlignLeft|Qt::AlignVCenter);
        const auto name=index.data(NameRole).toString();
        const auto status=index.data(StatusRole).toString();
        p->setFont(title);p->setPen(ink);
        p->drawText(QRect(nameRect.left(),y,nameRect.width(),titleMetrics.height()),align,
            titleMetrics.elidedText(name,Qt::ElideRight,nameRect.width()));
        p->setFont(o.font);
        p->setPen(selected?ink:smallthingz::ChromePalette::mix(ink,base,.25));
        p->drawText(QRect(nameRect.left(),y+titleMetrics.height(),nameRect.width(),detailMetrics.height()),align,
            detailMetrics.elidedText(status,Qt::ElideRight,nameRect.width()));
        if(!selected) {
            p->setPen(smallthingz::ChromePalette::mix(base,ink,.12));
            p->drawLine(inner.left(),o.rect.bottom(),inner.right(),o.rect.bottom());
        }
        p->restore();
    }
};

class Panel final : public QWidget {
public:
    using Dispatch = std::function<void(Action)>;
    explicit Panel(Dispatch dispatch, QWidget *parent = nullptr,
                   Presentation presentation = Presentation::Interactive)
        : QWidget(parent), dispatch_(std::move(dispatch)),
          readOnly_(presentation==Presentation::ReadOnlyDesktop) {
        auto *layout = new QVBoxLayout(this);
        layout->setContentsMargins(12, 12, 12, 12);
        auto *heading = plain(tr("My devices"), this);
        QFont title = heading->font(); title.setBold(true); heading->setFont(title);
        layout->addWidget(heading);
        status_ = plain({}, this); status_->setObjectName("central-status"); layout->addWidget(status_);
        roster_ = new QListWidget(this); roster_->setObjectName("central-devices");
        roster_->setAccessibleName(tr("My linked devices"));
        roster_->setSelectionMode(QAbstractItemView::SingleSelection);
        roster_->setWordWrap(true); roster_->setResizeMode(QListView::Adjust);
        roster_->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
        useSlimBars(*roster_, QStringLiteral("central-device-scroll"));
        if(readOnly_) {
            roster_->setFrameShape(QFrame::NoFrame);
            roster_->setMinimumHeight(0);roster_->setSizePolicy(QSizePolicy::Expanding,QSizePolicy::Preferred);
            roster_->setUniformItemSizes(true);roster_->setMouseTracking(true);
            roster_->setItemDelegate(new DeviceRowDelegate(roster_));
            layout->addWidget(roster_);
        } else {
            roster_->setMinimumHeight(100);roster_->setSizePolicy(QSizePolicy::Expanding,QSizePolicy::Expanding);
            layout->addWidget(roster_,1);
        }
        empty_ = plain(tr("No other devices linked"), this); layout->addWidget(empty_);
        if(readOnly_) {
            // A distinct compact application status surface, not another
            // inactive action cluster. Keep the current platform palette.
            layout->addSpacing(8);
            auto *mailCard=new QWidget(this);mailCard->setObjectName("central-mail-card");
            mailCard->setAutoFillBackground(true);mailCard->setBackgroundRole(QPalette::Window);
            auto *card=new QVBoxLayout(mailCard);card->setContentsMargins(12,10,12,10);
            card->setSpacing(4);
            auto *mail=plain(tr("BetterMail"),mailCard);mail->setFont(title);card->addWidget(mail);
            mailText_=plain({},mailCard);mailText_->setObjectName("central-mail-status");card->addWidget(mailText_);
            layout->addWidget(mailCard);layout->addStretch(1);
        } else {
            addSlot(*layout, pair_, "central-pair");
            addSlot(*layout, unlink_, "central-unlink");
            reviewText_ = plain({}, this); reviewText_->setObjectName("central-review");
            layout->addWidget(reviewText_);
            addSlot(*layout, confirm_, "central-confirm");
            addSlot(*layout, cancel_, "central-cancel");
            auto *mail = plain(tr("BetterMail"), this); mail->setFont(title); layout->addWidget(mail);
            mailText_ = plain({}, this); mailText_->setObjectName("central-mail-status"); layout->addWidget(mailText_);
            addSlot(*layout, mail_, "central-mail");
        }
        expiry_.setSingleShot(true);
        connect(&expiry_, &QTimer::timeout, this, [this] { renderActions(); });
        connect(roster_, &QListWidget::currentRowChanged, this, [this] { renderActions(); });
        clearAvailable();
    }

    // GUI-thread only. Invalid/newer state retires the current owner locally;
    // a stale/duplicate serial cannot restore it or change what is visible.
    bool bind(const Snapshot &s) {
        if (closed_ || !s.serial || s.serial <= serial_) return false;
        serial_ = s.serial;
        if (!s.available) { retire(&s.owner); return true; }
        if (!valid(s) || s.owner.epoch < highestEpoch_ ||
            (s.owner.epoch == highestEpoch_ &&
             (retired_ || !(s.owner == lastOwner_) || s.actionRevision < lastRevision_ ||
              (s.actionRevision == lastRevision_ && !sameAuthority(s, snapshot_))))) {
            retire(&s.owner); return false;
        }
        const bool ownerChanged = s.owner.epoch > highestEpoch_;
        if (ownerChanged || s.actionRevision > lastRevision_) consumed_ = false;
        if (ownerChanged) {
            QSignalBlocker block(roster_);
            roster_->setCurrentRow(-1); roster_->clearSelection();
        }
        highestEpoch_ = s.owner.epoch; lastOwner_ = s.owner; lastRevision_ = s.actionRevision;
        retired_ = false;
        snapshot_ = s;
        renderRoster();
        renderActions();
        return true;
    }
    void dispose() {
        if (closed_) return;
        closed_ = true; dispatch_ = {}; retire();
    }
    ~Panel() override { expiry_.stop(); }
protected:
    void closeEvent(QCloseEvent *event) override { dispose(); QWidget::closeEvent(event); }
    void changeEvent(QEvent *event) override {
        QWidget::changeEvent(event);
        if(readOnly_&&roster_&&(event->type()==QEvent::FontChange||event->type()==QEvent::StyleChange)) {
            roster_->doItemsLayout();compactRoster();
        }
    }
private:
    struct Slot {
        QHBoxLayout *layout = nullptr;
        QPushButton *button = nullptr;
        QString name;
        std::optional<Action> action;
    };
    static QString tr(const char *text) { return QCoreApplication::translate("SmallThingzCentral", text); }
    static QLabel *plain(const QString &text, QWidget *parent) {
        auto *label = new QLabel(text, parent);
        label->setTextFormat(Qt::PlainText); label->setWordWrap(true);
        label->setTextInteractionFlags(Qt::NoTextInteraction);
        return label;
    }
    static bool token(const QString &s) { return !s.trimmed().isEmpty() && s.size() <= 192; }
    static bool display(const QString &s) { return !s.trimmed().isEmpty() && s.size() <= 256; }
    static QMap<QString, quint64> rosterStamp(const Snapshot &s) {
        QMap<QString, quint64> out;
        for (const auto &d : s.devices) out.insert(d.id, d.revision);
        return out;
    }
    static const Device *device(const Snapshot &s, const QString &id, quint64 rev) {
        for (const auto &d : s.devices) if (d.id == id && d.revision == rev) return &d;
        return nullptr;
    }
    static bool valid(const Snapshot &s) {
        if (!token(s.owner.scope) || !s.owner.epoch || !s.actionRevision ||
            s.devices.size() > 128 || rosterStamp(s).size() != s.devices.size() ||
            s.status.size() > 256 || s.mailStatus.size() > 256) return false;
        for (const auto &d : s.devices)
            if (!token(d.id) || !d.revision || !display(d.name) || !display(d.status)) return false;
        if (!s.review) return true;
        const auto &r = *s.review;
        if (r.kind != ReviewKind::Pair && r.kind != ReviewKind::Unlink) return false;
        if (!token(r.receipt) || !token(r.deviceId) || !r.deviceRevision ||
            !display(r.deviceName) || r.expiry.isForever() || r.expiry.deadline() <= 0 ||
            r.expiry.remainingTime() > 120000) return false;
        if (r.kind == ReviewKind::Pair)
            return token(r.attempt) && display(r.compareCode) && r.compareCode.size() <= 32;
        return r.attempt.isEmpty() && r.compareCode.isEmpty() && device(s, r.deviceId, r.deviceRevision);
    }
    static bool sameAuthority(const Snapshot &a, const Snapshot &b) {
        return a.owner == b.owner && a.actionRevision == b.actionRevision &&
            a.canPair == b.canPair && a.canUnlink == b.canUnlink && a.canChangeMail == b.canChangeMail &&
            a.mailEnabled == b.mailEnabled && rosterStamp(a) == rosterStamp(b) && a.review == b.review;
    }
    void addSlot(QVBoxLayout &layout, Slot &slot, const QString &name) {
        slot.layout = new QHBoxLayout;
        slot.name = name;
        slot.layout->addStretch(1);
        layout.addLayout(slot.layout);
    }
    void setSlot(Slot &slot, const QString &text, std::optional<Action> action, bool visible = true) {
        if (!slot.button || slot.action != action) {
            if (slot.button) {
                slot.button->setDown(false); slot.button->setEnabled(false); slot.button->hide();
                disconnect(slot.button, nullptr, this, nullptr);
                slot.layout->removeWidget(slot.button); slot.button->deleteLater();
            }
            slot.button = new QPushButton(text, this); slot.button->setObjectName(slot.name);
            slot.button->setAutoDefault(false); slot.button->setDefault(false);
            slot.button->setSizePolicy(QSizePolicy::Preferred, QSizePolicy::Fixed);
            slot.layout->insertWidget(0, slot.button);
            slot.action = action;
            if (action) {
                auto *button = slot.button;
                auto *owner = &slot;
                connect(button, &QPushButton::clicked, this, [this, owner, button, expected = *action] {
                    if (closed_ || consumed_ || !snapshot_.available || snapshot_.busy ||
                        owner->button != button || !(owner->action == std::optional<Action>(expected)) ||
                        !(expected.owner == snapshot_.owner) || expected.actionRevision != snapshot_.actionRevision ||
                        (snapshot_.review && snapshot_.review->expiry.hasExpired())) return;
                    consumed_ = true;
                    renderActions();
                    auto dispatch = dispatch_;
                    if (dispatch) dispatch(expected); // callback may destroy this panel
                });
            }
        }
        slot.button->setText(text); slot.button->setEnabled(action.has_value()); slot.button->setVisible(visible);
    }
    Action action(Intent intent, const Device *d = nullptr, const Review *r = nullptr) const {
        Action a{intent, snapshot_.owner, snapshot_.actionRevision, {}, {}, {}, 0, false};
        if (d) { a.deviceId = d->id; a.deviceRevision = d->revision; }
        if (r) { a.deviceId = r->deviceId; a.deviceRevision = r->deviceRevision; a.reviewReceipt = r->receipt; a.attempt = r->attempt; }
        if (intent == Intent::SetMailSync) a.mailEnabled = !snapshot_.mailEnabled;
        return a;
    }
    void renderRoster() {
        QString selected; quint64 rev = 0;
        if (auto *item = roster_->currentItem()) {
            selected = item->data(Qt::UserRole).toString();
            rev = item->data(Qt::UserRole + 1).toULongLong();
        }
        QSignalBlocker block(roster_);
        bool sameOrder = roster_->count() == snapshot_.devices.size();
        for (int i = 0; sameOrder && i < roster_->count(); ++i) {
            auto *item = roster_->item(i); const auto &d = snapshot_.devices[i];
            sameOrder = item->data(Qt::UserRole).toString() == d.id &&
                item->data(Qt::UserRole + 1).toULongLong() == d.revision;
        }
        if (!sameOrder) {
            roster_->clear();
            QListWidgetItem *keep = nullptr;
            for (const auto &d : snapshot_.devices) {
                auto *item = new QListWidgetItem(roster_);
                item->setData(Qt::UserRole, d.id); item->setData(Qt::UserRole + 1, QVariant::fromValue(d.revision));
                if (d.id == selected && d.revision == rev) keep = item;
            }
            if (keep) roster_->setCurrentItem(keep); else roster_->setCurrentRow(-1);
        }
        for (int i = 0; i < roster_->count(); ++i) {
            const auto &d = snapshot_.devices[i];
            auto *item=roster_->item(i);
            item->setText(d.name + QStringLiteral("\n") + d.status);
            if(readOnly_) {
                item->setData(DeviceRowDelegate::NameRole,d.name);
                item->setData(DeviceRowDelegate::StatusRole,d.status);
                item->setData(Qt::AccessibleTextRole,d.name+QStringLiteral(", ")+d.status);
            }
        }
    }
    void compactRoster() {
        const int rows=qMin(roster_->count(),5);
        const bool show=snapshot_.available&&rows>0;
        roster_->setVisible(show);
        if(show)roster_->setMaximumHeight(rows*qMax(24,roster_->sizeHintForRow(0))+2);
    }
    void renderActions() {
        expiry_.stop();
        const auto &s = snapshot_;
        const bool live = !closed_ && s.available;
        if(readOnly_) {
            // This presentation has no mutation controls or review-code
            // display, even if an unsupported capability is supplied.
            empty_->setVisible(live&&s.devices.isEmpty());
            status_->setText(live?tr("Current device status · read-only"):tr("Provider unavailable. No current device list."));
            mailText_->setText(live?(s.mailStatus.isEmpty()?tr("Sync status unavailable"):s.mailStatus):tr("Sync status unavailable"));
            compactRoster();
            return;
        }
        const bool allowed = live && !s.busy && !consumed_ && static_cast<bool>(dispatch_);
        const bool idle = allowed && !s.review;
        empty_->setVisible(live && s.devices.isEmpty());
        status_->setText(live ? (s.status.isEmpty() ? tr("Provider available; status unavailable") : s.status) : tr("Provider unavailable. Linking and sync changes are disabled."));
        mailText_->setText(live ? (s.mailStatus.isEmpty() ? tr("Sync status unavailable") : s.mailStatus) : tr("Sync status unavailable"));
        const Device *selected = nullptr;
        if (auto *item = roster_->currentItem())
            selected = device(s, item->data(Qt::UserRole).toString(), item->data(Qt::UserRole+1).toULongLong());
        setSlot(pair_, tr("Link another device"), idle && s.canPair ? std::optional<Action>(action(Intent::StartPair)) : std::nullopt);
        setSlot(unlink_, tr("Review unlink"), idle && selected && s.canUnlink ? std::optional<Action>(action(Intent::ReviewUnlink, selected)) : std::nullopt);
        std::optional<Action> confirm, cancel;
        QString message;
        if (live && s.review) {
            const auto &r = *s.review;
            if (r.expiry.hasExpired()) {
                message = tr("Review expired. Ask the provider for a new review.");
            } else {
                expiry_.start(static_cast<int>(qMax<qint64>(1, r.expiry.remainingTime())));
                if (r.kind == ReviewKind::Pair) {
                    message = tr("Only link a device you own. Compare the code on both screens for %1.\n%2").arg(r.deviceName, r.compareCode);
                    if (allowed && s.canPair) confirm = action(Intent::ConfirmPair, nullptr, &r);
                } else if (const auto *d = device(s, r.deviceId, r.deviceRevision)) {
                    message = tr("Stop future sync with %1? Existing copies on that device may remain.").arg(d->name);
                    if (allowed && s.canUnlink) confirm = action(Intent::ConfirmUnlink, d, &r);
                }
                if (allowed) cancel = action(Intent::CancelReview, nullptr, &r);
            }
        }
        reviewText_->setText(message); reviewText_->setVisible(!message.isEmpty());
        setSlot(confirm_, s.review && s.review->kind == ReviewKind::Unlink ? tr("Confirm unlink") : tr("Codes match"), confirm, live && s.review.has_value());
        setSlot(cancel_, tr("Cancel review"), cancel, live && s.review.has_value());
        setSlot(mail_, s.mailEnabled ? tr("Pause BetterMail sync") : tr("Enable BetterMail sync"),
                idle && s.canChangeMail && !s.devices.isEmpty() ? std::optional<Action>(action(Intent::SetMailSync)) : std::nullopt);
    }
    void clearAvailable() {
        snapshot_ = Snapshot{};
        { QSignalBlocker block(roster_); roster_->clear(); }
        renderActions();
    }
    void retire(const Owner *observed = nullptr) {
        // A newer unavailable/malformed snapshot is not authority. But a
        // well-formed declared owner epoch is a retirement high-water mark;
        // neither that epoch nor a delayed lower one may become live later.
        if (observed && token(observed->scope) && observed->epoch > highestEpoch_) {
            highestEpoch_ = observed->epoch; lastOwner_ = *observed; lastRevision_ = 0;
        }
        retired_ = true; consumed_ = true; clearAvailable();
    }
    Dispatch dispatch_;
    Snapshot snapshot_;
    Owner lastOwner_;
    quint64 serial_ = 0, highestEpoch_ = 0, lastRevision_ = 0;
    bool retired_ = false, consumed_ = false, closed_ = false;
    const bool readOnly_;
    QLabel *status_=nullptr, *empty_=nullptr, *reviewText_=nullptr, *mailText_=nullptr;
    QListWidget *roster_=nullptr;
    Slot pair_, unlink_, confirm_, cancel_, mail_;
    QTimer expiry_;
};
} // namespace smallthingz::central
