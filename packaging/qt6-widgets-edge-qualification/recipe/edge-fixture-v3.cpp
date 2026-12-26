#include <QtWidgets>
#include <QAbstractEventDispatcher>
#include <QLibraryInfo>
#include <cstdio>
#include <cstdlib>

// A distro Qt build may send qFatal logging to journald. Record the exact
// failed fixture precondition on our own stderr before any abort.
static void fail(const char *where) {
    std::fprintf(stderr,"EDGE_FIXTURE_INVALID %s\n",where);
    std::fflush(stderr);
    std::abort();
}
static void check(bool ok, const char *where) { if (!ok) fail(where); }

template<class Base> class Probe final : public Base {
public:
    bool selecting() const { return this->state() == QAbstractItemView::DragSelectingState; }
    void cancelHeld() { this->stopAutoScroll(); this->setState(QAbstractItemView::NoState); }
};

static QSet<int> nativeTimers(QAbstractItemView &view) {
    const int interval = view.verticalScrollMode() == QAbstractItemView::ScrollPerItem ? 150 : 50;
    QSet<int> ids;
    for (const auto &t : QAbstractEventDispatcher::instance()->registeredTimers(&view))
        if (t.interval == interval) ids.insert(t.timerId);
    return ids;
}
static void mouse(QAbstractItemView &view, QEvent::Type kind, QPoint point,
                  Qt::MouseButton button, Qt::MouseButtons buttons) {
    auto *vp = view.viewport();
    QMouseEvent ev(kind, point, vp->mapToGlobal(point), button, buttons, Qt::ControlModifier);
    QApplication::sendEvent(vp, &ev);
}
static void settle(int ms) {
    QEventLoop loop;
    QTimer::singleShot(ms, &loop, &QEventLoop::quit);
    loop.exec();
}
static bool waitAdvance(QScrollBar &bar, int value, bool bottom) {
    QEventLoop loop;
    auto c = QObject::connect(&bar, &QScrollBar::valueChanged, &loop, [&](int n) {
        if ((bottom && n > value) || (!bottom && n < value)) loop.quit();
    });
    QTimer::singleShot(800, &loop, &QEventLoop::quit);
    loop.exec();
    QObject::disconnect(c);
    return bottom ? bar.value() > value : bar.value() < value;
}

template<class View>
static bool edgeCase(View &view, QStandardItemModel &model, bool bottom, const char *name, bool tree) {
    auto *bar = view.verticalScrollBar();
    auto *vp = view.viewport();
    bar->setValue(bottom ? bar->minimum() : bar->maximum()/2);
    QApplication::processEvents();
    check(bar->maximum() > 10 && (bottom ? bar->value() < bar->maximum()-4 : bar->value() > 4), "scroll range");
    check(view.hasAutoScroll() && view.autoScrollMargin() > 2 && vp->rect().height() > 160, "autoscroll admission");
    const int x = vp->width()/2;
    QPoint interior(x, vp->height()/2);
    if (!tree && !view.indexAt(interior).isValid()) {
        bool found=false;
        for (int dy=-vp->height()/8; dy<vp->height()/8 && !found; ++dy)
            for (int xx=vp->width()/4; xx<3*vp->width()/4 && !found; ++xx) {
                QPoint p(xx, vp->height()/2+dy);
                if (view.indexAt(p).isValid()) {interior=p;found=true;}
            }
        check(found,"icon interior cell");
    }
    const QModelIndex i = view.indexAt(interior);
    check(i.isValid() && view.visualRect(i).contains(interior), "interior row");
    QPoint edge(x, bottom ? vp->height()-1 : 0);
    if (!tree) {
        // In icon mode only actual admitted cells can start a selection. Pick
        // an existing cell within the configured real edge margin, no retry moves.
        bool found = false;
        for (int dy=0; dy<view.autoScrollMargin() && !found; ++dy)
            for (int xx=0; xx<vp->width() && !found; ++xx) {
                QPoint p(xx, bottom ? vp->height()-1-dy : dy);
                if (view.indexAt(p).isValid() && view.indexAt(p)!=i) {edge=p; found=true;}
            }
        check(found, "icon edge row");
    }
    check(view.indexAt(edge).isValid() && view.indexAt(edge) != i, "distinct edge row");
    if (tree && bottom)
        check(view.visualRect(view.indexAt(edge)).bottom() > vp->rect().bottom(), "partially visible bottom row");
    view.selectionModel()->clearSelection();
    mouse(view, QEvent::MouseButtonPress, interior, Qt::LeftButton, Qt::LeftButton);
    check(view.currentIndex() == i, "press current");
    const int before = bar->value();
    const auto beforeTimers = nativeTimers(view);
    check(beforeTimers.isEmpty(), "no prior edge timer");
    // Exactly one physical-equivalent edge move, then no more movement until
    // the existing native timer has either scrolled or failed to arm.
    mouse(view, QEvent::MouseMove, edge, Qt::NoButton, Qt::LeftButton);
    check(view.selecting() && view.currentIndex().isValid() && view.currentIndex() != i, "edge changed current");
    const int afterMove = bar->value();
    const auto armed = nativeTimers(view);
    std::fprintf(stderr, "EDGE_CASE %s %s before=%d after_move=%d current=%d armed=%lld\n",
                 name, bottom?"bottom":"top", before, afterMove, view.currentIndex().row(),
                 static_cast<long long>(armed.size()));
    if (armed.isEmpty()) {
        // Baseline reports an actual missing timer; it is not a successful
        // autoscroll result. Release and prove no stale timer.
        mouse(view, QEvent::MouseButtonRelease, edge, Qt::LeftButton, Qt::NoButton);
        check(nativeTimers(view).isEmpty(), "baseline release");
        return false;
    }
    check(armed.size() == 1, "exact native timer");
    check(waitAdvance(*bar, afterMove, bottom), "held single edge timer advances");
    const auto afterTick = nativeTimers(view);
    check(afterTick == armed, "timer identity while held");
    // An ordinary additional edge motion must not restart/reset the timer.
    mouse(view, QEvent::MouseMove, edge, Qt::NoButton, Qt::LeftButton);
    check(nativeTimers(view) == armed, "no reset on edge move");
    mouse(view, QEvent::MouseMove, interior, Qt::NoButton, Qt::LeftButton);
    const int afterInterior = bar->value();
    settle(250);
    check(nativeTimers(view).isEmpty() && bar->value() == afterInterior, "leave edge stops");
    // Re-enter edge from real interior; first movement must arm again.
    mouse(view, QEvent::MouseMove, edge, Qt::NoButton, Qt::LeftButton);
    check(nativeTimers(view).size() == 1, "reentry arms");
    const int beforeRelease = bar->value();
    mouse(view, QEvent::MouseButtonRelease, edge, Qt::LeftButton, Qt::NoButton);
    check(nativeTimers(view).isEmpty() && !view.selecting(), "release clears");
    settle(250);
    check(bar->value() == beforeRelease && nativeTimers(view).isEmpty(), "no stale timer after release");
    std::fprintf(stderr, "EDGE_CASE_PASS %s %s single-hold progress, timer stable, leave/release stop\n",name,bottom?"bottom":"top");
    return true;
}

template<class View>
static void cancelCurrent(View &view) {
    auto *bar = view.verticalScrollBar();
    bar->setValue(bar->maximum()/2);QApplication::processEvents();
    auto *vp=view.viewport();const QPoint first(vp->width()/2,vp->height()/2),edge(vp->width()/2,0);
    const auto index = view.indexAt(first);
    check(index.isValid() && view.indexAt(edge).isValid() && index != view.indexAt(edge), "cancel rows");
    mouse(view,QEvent::MouseButtonPress,first,Qt::LeftButton,Qt::LeftButton);
    bool cancelled=false;
    const auto c=QObject::connect(view.selectionModel(),&QItemSelectionModel::currentChanged,&view,[&](const QModelIndex&,const QModelIndex&){cancelled=true;view.cancelHeld();});
    mouse(view,QEvent::MouseMove,edge,Qt::NoButton,Qt::LeftButton);
    QObject::disconnect(c);
    check(cancelled && !view.selecting() && nativeTimers(view).isEmpty(), "current callback cancellation");
    mouse(view,QEvent::MouseButtonRelease,edge,Qt::LeftButton,Qt::NoButton);
    check(nativeTimers(view).isEmpty(),"cancel release");
    std::fputs("EDGE_CANCEL_CURRENT_CALLBACK_PASS no resurrection\n",stderr);
}

int main(int argc,char **argv) {
    QApplication app(argc,argv);
    check(app.platformName()==QStringLiteral("offscreen") && QString::fromLatin1(qVersion())==QStringLiteral("6.12.1"),"exact Qt/QPA");
    const bool baseline=app.arguments().contains(QStringLiteral("--baseline"));
    check(baseline != app.arguments().contains(QStringLiteral("--fixed")),"mode");
    QStandardItemModel model;
    for(int n=0;n<200;++n) {
        auto *row = new QStandardItem(QString("Synthetic %1").arg(n));
        row->setSizeHint(QSize(100,29));model.appendRow(row);
    }
    Probe<QTreeView> tree;
    tree.setModel(&model);tree.setHeaderHidden(true);tree.setRootIsDecorated(false);
    tree.setUniformRowHeights(true);tree.setSelectionBehavior(QAbstractItemView::SelectRows);
    tree.setSelectionMode(QAbstractItemView::ExtendedSelection);tree.setDragEnabled(false);
    tree.setEditTriggers(QAbstractItemView::NoEditTriggers);tree.setVerticalScrollMode(QAbstractItemView::ScrollPerItem);
    tree.resize(400,280);tree.show();app.processEvents();
    const int rowHeight=tree.visualRect(model.index(0,0)).height();
    check(rowHeight>4,"real row geometry");
    if (tree.viewport()->height()%rowHeight==0) {
        tree.resize(tree.width(),tree.height()+rowHeight/2);app.processEvents();
    }
    const bool tb=edgeCase(tree,model,true,"tree",true);
    const bool tt=edgeCase(tree,model,false,"tree",true);
    cancelCurrent(tree);tree.hide();app.processEvents();
    // A full-cell icon size makes both real edge hit targets deterministic.
    // The tree uses its own 29px row heights and per-item scroll mode.
    QStandardItemModel icons;
    for(int n=0;n<200;++n) {
        auto *row=new QStandardItem(QString("Synthetic icon %1").arg(n));
        row->setSizeHint(QSize(94,74));icons.appendRow(row);
    }
    Probe<QListView> list;
    list.setModel(&icons);list.setViewMode(QListView::IconMode);list.setFlow(QListView::LeftToRight);
    list.setWrapping(true);list.setGridSize(QSize(94,74));list.setMovement(QListView::Static);
    list.setSelectionMode(QAbstractItemView::ExtendedSelection);list.setDragEnabled(false);
    list.setEditTriggers(QAbstractItemView::NoEditTriggers);list.setVerticalScrollMode(QAbstractItemView::ScrollPerPixel);
    list.resize(400,280);list.show();app.processEvents();
    const bool lb=edgeCase(list,icons,true,"list",false);
    const bool lt=edgeCase(list,icons,false,"list",false);
    if (baseline) {
        check(!tb && !tt,"baseline exact tree first-edge defect");
        std::fprintf(stderr,"QT_ITEMVIEW_EDGE_BASELINE_CONFIRMED tree bottom=%d top=%d list bottom=%d top=%d\n",tb,tt,lb,lt);
    } else {
        check(tb && tt && lb && lt,"fixed all native edge cases");
        std::fputs("QT_ITEMVIEW_EDGE_FIXED_PASS tree/list top/bottom, hold progress, timer ownership and cancellation\n",stderr);
    }
    return 0;
}
