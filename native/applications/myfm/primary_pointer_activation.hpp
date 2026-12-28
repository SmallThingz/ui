#pragma once
#include <QAbstractItemView>
#include <QMouseEvent>

namespace MyfmPrimaryPointer {
// QAbstractItemView::doubleClicked carries only an index and Qt emits it
// for non-primary mouse buttons too. File opening/navigation must never
// use that signal for right/middle double-clicks. Keep independent native
// ContextMenu events and ordinary press/release selection untouched.
inline bool suppress(QMouseEvent*event){
 if(event->button()==Qt::LeftButton)return false;
 event->accept();return true;
}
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
