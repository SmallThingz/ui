#pragma once
#include <QAbstractItemView>
#include <QMouseEvent>
#include <QApplication>
#include <QPersistentModelIndex>
#include <utility>

namespace MyfmPrimaryPointer {
// QAbstractItemView::doubleClicked carries only an index and Qt emits it
// for non-primary mouse buttons too. File opening/navigation must never
// use that signal for right/middle double-clicks. Keep independent native
// ContextMenu events and ordinary press/release selection untouched.
inline bool suppress(QMouseEvent*event){
 if(event->button()==Qt::LeftButton)return false;
 event->accept();return true;
}
// Only the actual second primary press arms activation. Release on the
// same current index within Qt's existing drag threshold admits it once.
// Movement, another press or cancellation retires this original receipt;
// no timer, synthetic pointer event or invented native drag serial.
class ReleaseActivation final {
    QPersistentModelIndex index;
    QPoint origin;
public:
    void cancel(){index=QPersistentModelIndex();}
    void arm(const QPersistentModelIndex&hit,const QMouseEvent&event){
        cancel();
        if(hit.isValid()&&event.button()==Qt::LeftButton&&
           event.buttons()==Qt::LeftButton&&event.modifiers()==Qt::NoModifier){
            index=hit;origin=event.position().toPoint();
        }
    }
    void observeMove(const QMouseEvent&event){
        if(index.isValid()&&(event.buttons()!=Qt::LeftButton||
           event.modifiers()!=Qt::NoModifier||
           (event.position().toPoint()-origin).manhattanLength()>=QApplication::startDragDistance()))cancel();
    }
    QModelIndex release(const QAbstractItemView&view,const QMouseEvent&event){
        const auto hit=std::exchange(index,QPersistentModelIndex());
        if(!hit.isValid()||hit.model()!=view.model()||event.button()!=Qt::LeftButton||
           event.buttons()!=Qt::NoButton||event.modifiers()!=Qt::NoModifier||
           (event.position().toPoint()-origin).manhattanLength()>=QApplication::startDragDistance()||
           view.indexAt(event.position().toPoint())!=hit)return {};
        return hit;
    }
};
// Plain item views (search, app chooser, Places) use the same protection
// at the actual viewport event route, before Qt can emit an activation.
class Filter final:public QObject {
public:
 explicit Filter(QAbstractItemView*view):QObject(view){view->viewport()->installEventFilter(this);}
protected:
 bool eventFilter(QObject*,QEvent*event)override{
  return event->type()==QEvent::MouseButtonDblClick&&suppress(static_cast<QMouseEvent*>(event));
 }
};
inline void install(QAbstractItemView*view){new Filter(view);}
}
