#pragma once
#include <QApplication>
#include <QMenu>
#include <QMouseEvent>

// A real secondary press requests context, not an action. Unlike a left
// click, it must never activate a QMenu action (Qt permits that on Linux).
// When it repeats at the original anchor, re-enter exec in that exact
// input turn so the current genuine serial owns the new xdg_popup. On
// other action rows, keep the current menu and never execute; a non-action
// border press dismisses it.
class ContextAnchorMenu final:public QMenu {
    QPoint anchor_;
    bool rightInvocation_=false, reopen_=false, primaryHeld_=false;
    bool consumePress(QMenu*menu,QMouseEvent*event){
        if(event->button()==Qt::LeftButton){
            // Admit only a primary press received by this context chain, not
            // a release from an earlier gesture on the underlying view.
            primaryHeld_=event->buttons()==Qt::LeftButton;
            if(primaryHeld_)return false;
            event->accept();return true;
        }
        primaryHeld_=false;
        event->accept();
        if(event->spontaneous()&&event->button()==Qt::RightButton){
            reopen_=menu==this&&rightInvocation_&&event->buttons()==Qt::RightButton&&
                event->globalPosition().toPoint()==anchor_;
            if(reopen_||!menu->actionAt(event->position().toPoint()))close();
        }
        return true;
    }
    bool consumeRelease(QMouseEvent*event){
        const bool admitted=primaryHeld_&&event->button()==Qt::LeftButton&&event->buttons()==Qt::NoButton;
        primaryHeld_=false;
        if(admitted)return false;
        event->accept();return true;
    }
    void installSubmenuFilters(QMenu*menu){
        for(auto*action:menu->actions())if(auto*child=action->menu()){
            child->installEventFilter(this);
            installSubmenuFilters(child);
        }
    }
public:
    using QMenu::QMenu;
    template<class Current>
    void execAnchored(const QPoint&anchor,Current&&current){
        anchor_=anchor;
        rightInvocation_=QApplication::mouseButtons().testFlag(Qt::RightButton);
        installSubmenuFilters(this);
        do {
            reopen_=primaryHeld_=false;
            QMenu::exec(anchor_);
        } while(reopen_&&current());
        rightInvocation_=false;
    }
protected:
    void mousePressEvent(QMouseEvent*event)override{
        if(!consumePress(this,event))QMenu::mousePressEvent(event);
    }
    void mouseDoubleClickEvent(QMouseEvent*event)override{
        if(!consumePress(this,event))QMenu::mouseDoubleClickEvent(event);
    }
    void mouseReleaseEvent(QMouseEvent*event)override{
        if(!consumeRelease(event))QMenu::mouseReleaseEvent(event);
    }
    bool eventFilter(QObject*watched,QEvent*event)override{
        if(auto*child=qobject_cast<QMenu*>(watched)){
            if(event->type()==QEvent::MouseButtonPress||event->type()==QEvent::MouseButtonDblClick){
                if(consumePress(child,static_cast<QMouseEvent*>(event)))return true;
            }else if(event->type()==QEvent::MouseButtonRelease){
                if(consumeRelease(static_cast<QMouseEvent*>(event)))return true;
            }
        }
        return QMenu::eventFilter(watched,event);
    }
};
