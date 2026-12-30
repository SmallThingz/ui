// Focused actual QWidget event-path regression. Synthetic local events
// qualify activation/selection state only; independent real Wayland
// pointer serial+drop/content tests qualify native drag admission.
#include "../file_drag.hpp"
#include "../selection_band.hpp"
#include <cstdio>

template<class View,class Cancel>
bool exercise(View&view,Cancel cancel){
    QStandardItemModel model;
    for(int n=0;n<5;++n)model.appendRow(new QStandardItem(QStringLiteral("Owned %1").arg(n)));
    view.setModel(&model);view.setSelectionMode(QAbstractItemView::ExtendedSelection);
    view.setDragEnabled(false);view.setEditTriggers(QAbstractItemView::NoEditTriggers);
    view.resize(500,340);view.show();view.setFocus();QApplication::processEvents();
    const auto row=model.index(0,0),other=model.index(1,0);
    const auto point=view.visualRect(row).center();
    if(!view.indexAt(point).isValid())return false;
    const auto far=point+QPoint(QApplication::startDragDistance()+20,0);
    int activated=0,dragged=0;
    QPersistentModelIndex last;
    const auto activationConnection=QObject::connect(&view,&QAbstractItemView::doubleClicked,&view,[&](const QModelIndex&i){++activated;last=i;});
    view.beginFileDrag=[&]{++dragged;};
    auto send=[&](QEvent::Type type,QPoint p,Qt::MouseButton button,Qt::MouseButtons buttons,Qt::KeyboardModifiers mods=Qt::NoModifier){
        QMouseEvent event(type,QPointF(p),QPointF(view.viewport()->mapToGlobal(p)),button,buttons,mods);
        QApplication::sendEvent(view.viewport(),&event);
    };
    auto first=[&]{send(QEvent::MouseButtonPress,point,Qt::LeftButton,Qt::LeftButton);send(QEvent::MouseButtonRelease,point,Qt::LeftButton,Qt::NoButton);};
    auto second=[&](Qt::KeyboardModifiers mods=Qt::NoModifier){send(QEvent::MouseButtonDblClick,point,Qt::LeftButton,Qt::LeftButton,mods);};
    auto release=[&](QPoint p,Qt::KeyboardModifiers mods=Qt::NoModifier){send(QEvent::MouseButtonRelease,p,Qt::LeftButton,Qt::NoButton,mods);};
    first();second();if(activated||dragged)return false;
    release(point);if(activated!=1||last!=row||dragged)return false;
    // Same event sequence, but the actual existing drag tracking receives
    // movement before release. Selection remains the original selected set.
    first();view.selectAll();second();if(activated!=1)return false;
    send(QEvent::MouseMove,far,Qt::NoButton,Qt::LeftButton);
    if(dragged!=1||activated!=1||!view.selectionModel()->isSelected(other))return false;
    release(point);if(activated!=1||dragged!=1)return false;
    // Cancellation/route replacement, then stale release, cannot activate.
    first();second();cancel();release(point);if(activated!=1||dragged!=1)return false;
    // Modifier selection is not a file-open or drag gesture.
    first();second(Qt::ControlModifier);release(point,Qt::ControlModifier);
    if(activated!=1||dragged!=1)return false;
    send(QEvent::MouseButtonDblClick,point,Qt::RightButton,Qt::RightButton);
    send(QEvent::MouseButtonRelease,point,Qt::RightButton,Qt::NoButton);
    if(activated!=1||dragged!=1)return false;
    // A later deliberate fresh gesture is still functional.
    first();second();release(point);if(activated!=2||last!=row||dragged!=1)return false;
    QObject::disconnect(activationConnection);
    view.beginFileDrag={};view.setModel(nullptr);view.hide();
    return true;
}
int main(int argc,char**argv){
    QApplication app(argc,argv);
    FileGrid grid;
    if(!exercise(grid,[&]{grid.cancelRouteGesture();}))return 1;
    SelectionBandTree tree;tree.setSelectionBehavior(QAbstractItemView::SelectRows);
    if(!exercise(tree,[&]{tree.cancelDragGesture();}))return 2;
    std::puts("EXACT_PRIMARY_SECOND_RELEASE_ACTIVATION_GRID_TRASH_DRAG_CANCEL_MODIFIER_PASS");
}
