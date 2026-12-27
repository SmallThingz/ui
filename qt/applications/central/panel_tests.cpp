// SPDX-License-Identifier: Apache-2.0
#include <smallthingz/central/panel.hpp>
#include <QEventLoop>
#include <QPointer>
#include <cstdlib>

using namespace smallthingz::central;
#define CHECK(x) do { if (!(x)) qFatal("Central presentation check failed: %s", #x); } while(false)
static QPushButton *button(Panel &p, const char *name) {
    // A retired hidden button may still await deleteLater; only the newest
    // logical slot is visible, never inspect a retired one as current.
    for (auto *b : p.findChildren<QPushButton *>(name)) if (!b->isHidden()) return b;
    qFatal("Current presentation button missing: %s", name);
    return nullptr;
}
static QLabel *label(Panel &p, const char *name) { return p.findChild<QLabel *>(name); }
static QListWidget *roster(Panel &p) { return p.findChild<QListWidget *>("central-devices"); }
static Snapshot ready(quint64 serial, quint64 epoch = 1, quint64 revision = 1) {
    Snapshot s;
    s.serial = serial; s.available = true; s.owner = {"synthetic-owner", epoch}; s.actionRevision = revision;
    s.status = "Synthetic provider status"; s.mailStatus = "Not enrolled";
    s.devices = {{"tablet", "Test tablet", "Offline", 2}, {"laptop", "Test laptop", "Online", 7}};
    return s;
}
static Review pairReview(const char *receipt, const char *attempt, int ms = 30000) {
    return {ReviewKind::Pair, receipt, attempt, "candidate", "Synthetic device", "123 456", 3, QDeadlineTimer(ms, Qt::PreciseTimer)};
}
static Review unlinkReview() {
    return {ReviewKind::Unlink, "unlink-reviewed", {}, "tablet", "Test tablet", {}, 2, QDeadlineTimer(30000, Qt::PreciseTimer)};
}
static void show(Panel &p) { p.resize(440, 620); p.show(); QApplication::processEvents(); }

static void unavailableAndCapability() {
    QList<Action> a; Panel p([&](Action x){a.append(x);}); show(p);
    CHECK(!button(p,"central-pair")->isEnabled() && !button(p,"central-unlink")->isEnabled() && !button(p,"central-mail")->isEnabled());
    auto s = ready(1); CHECK(p.bind(s)); roster(p)->setCurrentRow(0);
    CHECK(!button(p,"central-pair")->isEnabled() && !button(p,"central-unlink")->isEnabled() && !button(p,"central-mail")->isEnabled());
    s.serial = 2; s.actionRevision = 2; s.canPair = true; s.canUnlink = true;
    CHECK(p.bind(s)); CHECK(button(p,"central-pair")->isEnabled() && button(p,"central-unlink")->isEnabled());
    QPointer<QPushButton> old(button(p,"central-pair")); old->click(); CHECK(a.size() == 1);
    CHECK(a.front().intent == Intent::StartPair && a.front().owner == s.owner && a.front().actionRevision == 2);
    if (old) QMetaObject::invokeMethod(old, "clicked", Qt::DirectConnection, Q_ARG(bool,false));
    s.serial = 3; CHECK(p.bind(s)); CHECK(!button(p,"central-pair")->isEnabled() && a.size() == 1);
    s.serial = 4; s.actionRevision = 3; s.canPair = false; s.canUnlink = false; s.canChangeMail = true;
    CHECK(p.bind(s)); button(p,"central-mail")->click(); CHECK(a.size() == 2 && a.back().intent == Intent::SetMailSync && a.back().mailEnabled);
    Snapshot offline; offline.serial = 5; CHECK(p.bind(offline)); CHECK(roster(p)->count() == 0);
    CHECK(!button(p,"central-mail")->isEnabled() && label(p,"central-status")->text().contains("unavailable"));
    qInfo("CENTRAL_PRESENTATION_UNAVAILABLE_CAPABILITY_PASS");
}
static void pairExpiryAndOwnership() {
    QList<Action> a; Panel p([&](Action x){a.append(x);}); show(p);
    auto s = ready(1); s.canPair = true; s.review = pairReview("first-review","first-attempt");
    CHECK(p.bind(s)); auto *first = button(p,"central-confirm"); CHECK(first->isEnabled());
    s.serial = 2; s.status = "Updated";
    CHECK(p.bind(s)); CHECK(button(p,"central-confirm") == first);
    QPointer<QPushButton> old(first);
    s.serial = 3; s.actionRevision = 2; s.review = pairReview("second-review","second-attempt");
    CHECK(p.bind(s)); CHECK(button(p,"central-confirm") != first);
    if (old) QMetaObject::invokeMethod(old, "clicked", Qt::DirectConnection, Q_ARG(bool,false));
    CHECK(a.isEmpty()); button(p,"central-confirm")->click(); CHECK(a.size() == 1);
    CHECK(a.back().intent == Intent::ConfirmPair && a.back().reviewReceipt == "second-review" && a.back().attempt == "second-attempt" && a.back().deviceRevision == 3);
    s.serial = 4; s.actionRevision = 3; s.review = pairReview("expired-review","expired-attempt",30);
    CHECK(p.bind(s)); QEventLoop loop; QTimer::singleShot(90,&loop,&QEventLoop::quit); loop.exec();
    CHECK(!button(p,"central-confirm")->isEnabled() && !button(p,"central-cancel")->isEnabled());
    CHECK(!label(p,"central-review")->text().contains("123 456") && a.size() == 1);
    s.serial = 5; s.owner.epoch = 2; s.owner.scope = "other-owner"; s.actionRevision = 1;
    s.review.reset(); CHECK(p.bind(s));
    auto stale = s; stale.serial = 6; stale.owner.epoch = 1; stale.owner.scope = "synthetic-owner";
    CHECK(!p.bind(stale)); CHECK(!button(p,"central-pair")->isEnabled() && roster(p)->count() == 0);
    s.serial = 7; CHECK(!p.bind(s)); // unavailable/invalid retired the owner
    s.serial = 8; s.owner.epoch = 3; s.owner.scope = "synthetic-owner";
    CHECK(p.bind(s)); CHECK(button(p,"central-pair")->isEnabled());
    qInfo("CENTRAL_PRESENTATION_PAIR_EXPIRY_OWNER_PASS");
}
static void unlinkReviewAndLifetime() {
    QList<Action> a; Panel p([&](Action x){a.append(x);}); show(p);
    auto s = ready(1); s.canUnlink = true; CHECK(p.bind(s));
    roster(p)->setCurrentRow(0); auto *first = button(p,"central-unlink"); CHECK(first->isEnabled());
    s.serial = 2; s.devices[0].status = "Connecting"; std::swap(s.devices[0],s.devices[1]); CHECK(p.bind(s));
    CHECK(roster(p)->currentItem()->data(Qt::UserRole).toString() == "tablet" && button(p,"central-unlink") == first);
    first->click(); CHECK(a.size() == 1 && a.front().intent == Intent::ReviewUnlink && a.front().deviceId == "tablet" && a.front().deviceRevision == 2);
    s.serial = 3; s.actionRevision = 2; s.review = unlinkReview(); CHECK(p.bind(s));
    auto *review = button(p,"central-confirm"); CHECK(review->isEnabled());
    QPointer<QPushButton> old(review);
    // Same visible ID, different authoritative row: stale review cannot confirm.
    s.serial = 4; s.actionRevision = 3; s.devices[1].revision = 8; CHECK(!p.bind(s));
    if (old) QMetaObject::invokeMethod(old,"clicked",Qt::DirectConnection,Q_ARG(bool,false));
    CHECK(a.size() == 1 && !button(p,"central-pair")->isEnabled());
    s = ready(5,2,1); s.canUnlink = true; s.review = unlinkReview(); CHECK(p.bind(s));
    button(p,"central-confirm")->click(); CHECK(a.size() == 2 && a.back().intent == Intent::ConfirmUnlink && a.back().reviewReceipt == "unlink-reviewed");
    s.serial = 6; s.actionRevision = 2; s.review = unlinkReview(); s.review->receipt = "fresh-cancel"; CHECK(p.bind(s));
    button(p,"central-cancel")->click(); CHECK(a.size() == 3 && a.back().intent == Intent::CancelReview && a.back().reviewReceipt == "fresh-cancel");
    s.serial = 7; s.actionRevision = 3; s.review.reset(); s.canPair = true; CHECK(p.bind(s)); QPointer<QPushButton> closing(button(p,"central-pair"));
    p.close(); if (closing) QMetaObject::invokeMethod(closing,"clicked",Qt::DirectConnection,Q_ARG(bool,false));
    s.serial = 8; CHECK(!p.bind(s) && a.size() == 3);
    qInfo("CENTRAL_PRESENTATION_UNLINK_LIFETIME_PASS");
}
static void stateValidationPaletteAndLayout() {
    QList<Action> a; Panel p([&](Action x){a.append(x);}); show(p);
    auto s = ready(1); s.canPair = true; s.devices[0].name = "<a href='synthetic'>plain</a>";
    CHECK(p.bind(s)); CHECK(roster(p)->item(0)->text().startsWith("<a href="));
    auto *pair = button(p,"central-pair");
    auto previous = qApp->palette(); auto changed = previous; changed.setColor(QPalette::WindowText,QColor("#d1f0ae"));
    qApp->setPalette(changed); QApplication::processEvents();
    CHECK(label(p,"central-status")->palette().color(QPalette::WindowText) == QColor("#d1f0ae"));
    qApp->setPalette(previous);
    p.resize(320,620); QApplication::processEvents(); CHECK(pair->geometry().right() <= p.width() && roster(p)->width() > 0);
    s.serial = 2; s.canPair = false; CHECK(!p.bind(s)); // capability changed without a new action revision
    CHECK(!button(p,"central-pair")->isEnabled());
    auto duplicate = ready(3,2,1); duplicate.devices[1].id = duplicate.devices[0].id; CHECK(!p.bind(duplicate));
    CHECK(a.isEmpty() && roster(p)->count() == 0);
    // Preserve the owner epoch high-water even if no usable snapshot arrived.
    for (bool unavailable : {true, false}) {
        Panel other([](Action){qFatal("unexpected stale-owner action");}); show(other);
        auto firstOwner = ready(1,1,1); firstOwner.canUnlink = true; CHECK(other.bind(firstOwner));
        roster(other)->setCurrentRow(0); CHECK(button(other,"central-unlink")->isEnabled());
        auto higher = ready(2,3,1);
        if (unavailable) higher.available = false;
        else higher.devices[1].id = higher.devices[0].id;
        CHECK(other.bind(higher) == unavailable);
        auto delayed = ready(3,2,1); delayed.canPair = true; CHECK(!other.bind(delayed));
        delayed.serial = 4; delayed.owner.epoch = 3; CHECK(!other.bind(delayed));
        delayed.serial = 5; delayed.owner.epoch = 4; delayed.canUnlink = true; CHECK(other.bind(delayed));
        CHECK(roster(other)->currentRow() == -1 && button(other,"central-pair")->isEnabled());
        roster(other)->setCurrentRow(0); CHECK(button(other,"central-unlink")->isEnabled());
        // Same visible IDs and row versions under a different live owner.
        delayed.serial = 6; delayed.owner.epoch = 5; delayed.owner.scope = "next-owner";
        CHECK(other.bind(delayed)); CHECK(roster(other)->currentRow() == -1);
        CHECK(!button(other,"central-unlink")->isEnabled());
    }
    qInfo("CENTRAL_PRESENTATION_VALIDATION_PALETTE_LAYOUT_PASS");
}
static void readOnlyDesktopPresentation() {
    QList<Action> a;
    Panel p([&](Action x){a.append(x);},nullptr,Presentation::ReadOnlyDesktop);
    show(p);
    auto hidden=[&] {
        for(auto name:{"central-pair","central-unlink","central-confirm","central-cancel","central-mail"})
            for(auto *b:p.findChildren<QPushButton*>(name))CHECK(b->isHidden()&&!b->isEnabled());
    };
    hidden();CHECK(p.findChildren<QPushButton*>().isEmpty()&&!roster(p)->isVisible());
    auto s=ready(1);s.canPair=true;s.canUnlink=true;s.canChangeMail=true;
    CHECK(p.bind(s));QApplication::processEvents();
    hidden();CHECK(roster(p)->isVisible()&&roster(p)->count()==2);
    CHECK(roster(p)->frameShape()==QFrame::NoFrame);
    CHECK(roster(p)->item(0)->data(DeviceRowDelegate::NameRole).toString()=="Test tablet");
    CHECK(roster(p)->item(0)->data(DeviceRowDelegate::StatusRole).toString()=="Offline");
    CHECK(roster(p)->item(0)->data(Qt::AccessibleTextRole).toString()=="Test tablet, Offline");
    CHECK(roster(p)->height()<=roster(p)->sizeHintForRow(0)*2+4&&roster(p)->height()<p.height()/2);
    auto *card=p.findChild<QWidget*>("central-mail-card");
    CHECK(card&&card->isVisible()&&card->geometry().top()>roster(p)->geometry().top());
    roster(p)->setCurrentRow(1);
    auto next=s;next.serial=2;std::swap(next.devices[0],next.devices[1]);CHECK(p.bind(next));
    CHECK(roster(p)->currentItem()->data(Qt::UserRole).toString()=="laptop"&&a.isEmpty());
    auto many=next;many.serial=3;many.actionRevision=2;
    for(int i=0;i<6;++i)many.devices.append({QStringLiteral("device-%1").arg(i),
        QStringLiteral("Synthetic device %1").arg(i),QStringLiteral("Linked"),quint64(i+10)});
    CHECK(p.bind(many));QApplication::processEvents();
    CHECK(roster(p)->count()==8&&roster(p)->height()<=5*roster(p)->sizeHintForRow(0)+4);
    CHECK(roster(p)->verticalScrollBar()->maximum()>0);
    auto *last=roster(p)->item(7);roster(p)->setCurrentItem(last);
    roster(p)->scrollToItem(last);QApplication::processEvents();
    CHECK(roster(p)->viewport()->rect().intersects(roster(p)->visualItemRect(last)));
    const auto id=last->data(Qt::UserRole).toString();const auto revision=last->data(Qt::UserRole+1);
    many.serial=4;std::swap(many.devices[0],many.devices[7]);
    CHECK(p.bind(many)&&roster(p)->currentItem()->data(Qt::UserRole).toString()==id
        &&roster(p)->currentItem()->data(Qt::UserRole+1)==revision&&a.isEmpty());
    auto previous=qApp->palette();auto changed=previous;
    changed.setColor(QPalette::Base,QColor("#202429"));changed.setColor(QPalette::Text,QColor("#e8e8e8"));
    changed.setColor(QPalette::Window,QColor("#292e33"));changed.setColor(QPalette::WindowText,QColor("#e8e8e8"));
    qApp->setPalette(changed);QApplication::processEvents();
    CHECK(!p.grab().isNull());qApp->setPalette(previous);
    Snapshot offline;offline.serial=5;CHECK(p.bind(offline));QApplication::processEvents();
    CHECK(!roster(p)->isVisible()&&roster(p)->count()==0&&a.isEmpty());hidden();
    qInfo("CENTERAL_PRESENTATION_READONLY_COMPACT_ROWS_PASS");
}
int main(int argc,char **argv) {
    QApplication app(argc,argv);
    unavailableAndCapability(); pairExpiryAndOwnership(); unlinkReviewAndLifetime(); stateValidationPaletteAndLayout();
    readOnlyDesktopPresentation();
    qInfo("CENTRAL_PUBLIC_PRESENTATION_4_PASS_NO_PROVIDER");
    qInfo("CENTERAL_PUBLIC_READONLY_PRESENTATION_1_PASS_NO_PROVIDER");
    return 0;
}
