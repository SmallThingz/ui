// SPDX-License-Identifier: MIT
#pragma once
#include <QEvent>
#include <QLayout>
#include <QObject>
#include <QPointer>
#include <QProgressBar>
#include <QWidget>

namespace smallthingz {
// One retained controller for an actual native QProgressBar. The bar is
// a paint-only sibling, never a row in the content layout. Its native
// palette/style, progress semantics and caller-owned range/value remain.
// Keep an accessible name on the supplied bar; it does not take key/mouse
// focus. An optional fixed header anchors the line immediately below it.
class PassiveTopEdgeProgress final : public QObject {
public:
    static PassiveTopEdgeProgress *attach(QProgressBar &bar,QWidget &host,
                                          QWidget *below=nullptr,int thickness=3){
        if(thickness<=0||!host.layout()||host.layout()->indexOf(&bar)>=0||
           (below&&(!host.isAncestorOf(below)||below==&bar)))return nullptr;
        return new PassiveTopEdgeProgress(bar,host,below,thickness);
    }
    void setActive(bool active){
        if(active_==active)return;
        active_=active;refresh();
    }
    bool active()const{return active_;}
protected:
    bool eventFilter(QObject *watched,QEvent *event)override{
        if(watched==host_||watched==anchor_){
            switch(event->type()){
            case QEvent::Show:case QEvent::Hide:case QEvent::Resize:
            case QEvent::Move:case QEvent::LayoutRequest:case QEvent::ParentChange:
                refresh();break;
            default:break;
            }
        }
        return QObject::eventFilter(watched,event);
    }
private:
    PassiveTopEdgeProgress(QProgressBar &bar,QWidget &host,QWidget *below,int thickness)
        :QObject(&host),host_(&host),anchor_(below),bar_(&bar),
         anchored_(below!=nullptr),thickness_(thickness){
        bar.hide();bar.setParent(&host);
        bar.setAttribute(Qt::WA_TransparentForMouseEvents,true);
        bar.setFocusPolicy(Qt::NoFocus);
        host.installEventFilter(this);
        if(below){
            below->installEventFilter(this);
            connect(below,&QObject::destroyed,this,[this]{anchor_.clear();refresh();});
        }
        refresh();
    }
    void refresh(){
        if(!host_||!bar_)return;
        QRect wanted=host_->contentsRect();
        bool ownerVisible=host_->isVisible();
        if(anchored_){
            if(!anchor_||!host_->isAncestorOf(anchor_)){bar_->hide();return;}
            const auto origin=anchor_->mapTo(host_,QPoint(0,0));
            wanted=QRect(origin+QPoint(0,anchor_->height()),QSize(anchor_->width(),thickness_));
            ownerVisible=ownerVisible&&anchor_->isVisible();
        }else wanted.setHeight(thickness_);
        wanted=wanted.intersected(host_->rect());
        const bool fits=!wanted.isEmpty()&&wanted.height()==thickness_;
        if(fits&&bar_->geometry()!=wanted)bar_->setGeometry(wanted);
        const bool show=active_&&ownerVisible&&fits;
        if(show&&bar_->isHidden()){bar_->raise();bar_->show();}
        else if(!show&&!bar_->isHidden())bar_->hide();
        else if(show)bar_->raise();
    }
    QPointer<QWidget> host_,anchor_;
    QPointer<QProgressBar> bar_;
    bool anchored_,active_=false;
    int thickness_;
};
}
