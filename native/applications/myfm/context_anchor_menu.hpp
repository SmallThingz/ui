#pragma once
#include <QApplication>
#include <QMenu>
#include <QMouseEvent>

// A context menu owns its interactive actions, but not the non-action
// border at the original invocation point. A real stationary right press
// there requests the same still-current context again. Qt Wayland does not
// replay a press consumed by a popup; close it synchronously and re-enter
// exec on that exact input turn, so the current real serial still owns the
// new xdg_popup. Never synthesize input or reopen after a route change.
class ContextAnchorMenu final:public QMenu {
    QPoint anchor_;
    bool rightInvocation_=false, reopen_=false;
public:
    using QMenu::QMenu;
    template<class Current>
    void execAnchored(const QPoint&anchor,Current&&current){
        anchor_=anchor;
        rightInvocation_=QApplication::mouseButtons().testFlag(Qt::RightButton);
        do {
            reopen_=false;
            QMenu::exec(anchor_);
        } while(reopen_&&current());
        rightInvocation_=false;
    }
protected:
    void mousePressEvent(QMouseEvent*event)override{
        if(rightInvocation_&&event->spontaneous()&&event->button()==Qt::RightButton&&
           event->buttons()==Qt::RightButton&&event->globalPosition().toPoint()==anchor_&&
           !actionAt(event->position().toPoint())){
            reopen_=true;
            event->accept();
            close();
            return;
        }
        QMenu::mousePressEvent(event);
    }
};
