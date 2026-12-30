#pragma once
#include <QtWidgets>
#include <QBasicTimer>
#include "drag_appearance.hpp"
#include "primary_pointer_activation.hpp"
#include <functional>
#include <utility>

// QTreeView supports native extended drag selection but (unlike QListView)
// has no selectionRectVisible property. Paint only the selection gesture's
// area, without replacing Qt's selection model, drag, or autoscroll handling.
// Qt may remain in NoState while the rectangle intersects no row. The
// admitted press and drag threshold, not Qt selection state, own the paint.
class SelectionBandTree final : public QTreeView {
    QPoint anchor, cursor;
    MyfmPrimaryPointer::ReleaseActivation doubleActivation;
    QRect band;
    bool tracking=false, moved=false, bandCancelled=false;
    // An empty horizontal gutter is not an item, but its Y coordinate still
    // intersects a real row. Qt's invalid pressedIndex otherwise uses its
    // unrelated current/bottom anchor for extended selection.
    bool gutterTracking=false;
    QBasicTimer gutterScrollTimer;
    QPersistentModelIndex gutterAnchor,gutterTarget;
    QItemSelection gutterPrevious;
    Qt::KeyboardModifiers gutterModifiers=Qt::NoModifier;
    QModelIndex rowAtY(int y) const {
        if(!model()||y<0||y>=viewport()->height())return {};
        for(int logical=0;logical<header()->count();++logical){
            if(header()->isSectionHidden(logical))continue;
            const int left=qMax(0,header()->sectionViewportPosition(logical));
            const int right=qMin(viewport()->width(),header()->sectionViewportPosition(logical)+header()->sectionSize(logical));
            if(right>left){auto i=indexAt({left+(right-left)/2,y});if(i.isValid())return i.siblingAtColumn(0);}
        }
        return {};
    }
    int gutterScrollDirection()const{
        if(!gutterTracking||!moved||!hasAutoScroll()||!isEnabled()||!viewport()->isVisible()||cursor.x()<0||cursor.x()>=viewport()->width())return 0;
        const int margin=autoScrollMargin();auto*bar=verticalScrollBar();
        if(cursor.y()<margin&&bar->value()>bar->minimum())return -qBound(1,1+(margin-cursor.y())/qMax(1,margin/3),8);
        if(cursor.y()>=viewport()->height()-margin&&bar->value()<bar->maximum())return qBound(1,1+(cursor.y()-(viewport()->height()-margin))/qMax(1,margin/3),8);
        return 0;
    }
    void updateGutterAutoScroll(){
        if(gutterScrollDirection()){if(!gutterScrollTimer.isActive())gutterScrollTimer.start(50,this);}
        else gutterScrollTimer.stop();
    }
    void selectGutterBand(){
        if(!gutterTracking||!moved||!gutterAnchor.isValid()||!selectionModel())return;
        QItemSelection chosen;
        if(gutterModifiers.testFlag(Qt::ControlModifier)||gutterModifiers.testFlag(Qt::ShiftModifier))chosen=gutterPrevious;
        // SelectRows spans the entire visual row, including its blank
        // right-side gutter. The vertical anchor is the actual press.
        {
            const int h=viewport()->height();if(h<=0)return;
            const int y=qBound(0,cursor.y(),h-1);auto target=rowAtY(y);
            if(!target.isValid())for(int i=y-1;i>=0;--i){target=rowAtY(i);if(target.isValid())break;}
            if(target.isValid()&&target.parent()==gutterAnchor.parent()){
                const auto first=model()->index(qMin(target.row(),gutterAnchor.row()),0,target.parent());
                const auto last=model()->index(qMax(target.row(),gutterAnchor.row()),0,target.parent());
                QItemSelection range(first,last);
                // Full row ranges preserve the previous selection's column
                // identity when applying Ctrl symmetric difference.
                const auto lastColumn=model()->columnCount(target.parent())-1;
                if(lastColumn>0)range=QItemSelection(first,last.siblingAtColumn(lastColumn));
                if(gutterModifiers.testFlag(Qt::ControlModifier))chosen.merge(range,QItemSelectionModel::Toggle);
                else chosen.merge(range,QItemSelectionModel::Select);
                // Current-index changes invoke QTreeView::scrollTo and can
                // reenter scrollContentsBy while an older range is pending.
                // A gutter drag owns only selection until its release; keep
                // the exact endpoint without recursively requesting scroll.
                gutterTarget=target;
            }
        }
        selectionModel()->select(chosen,QItemSelectionModel::ClearAndSelect|QItemSelectionModel::Rows);
    }
    // The optional Trash file-drag path is separate from native selection
    // rubber-band behavior. Usage/ordinary trees leave the callback empty.
    QPersistentModelIndex dragAnchor;
    QItemSelection dragPrevious;
    MyfmDragAppearance::Item admittedDragItem;
    QPoint dragOrigin;
    bool dragTracking=false,dragConsumed=false,dragPressed=false,dragRevoked=false;
    quint64 dragGesture_=1;
    void advanceDragGesture(){admittedDragItem={};if(++dragGesture_==0)++dragGesture_;}
    void clearDragTracking(){dragTracking=false;dragAnchor=QPersistentModelIndex();dragPrevious.clear();}
    QPoint contentOffset() const {return {horizontalOffset(),verticalOffset()};}
    void updateBand(){
        const auto old=band;
        band=tracking&&moved
            ?QRect(anchor-contentOffset(),cursor).normalized().intersected(viewport()->rect())
            :QRect();
        if(old!=band)viewport()->update(old.united(band));
    }
    void cancelBand(){if(tracking){bandCancelled=true;stopAutoScroll();setState(QAbstractItemView::NoState);if(gutterTracking&&selectionModel())selectionModel()->select(gutterPrevious,QItemSelectionModel::ClearAndSelect);}clearBand();}
    void clearBand(){
        gutterScrollTimer.stop();tracking=moved=gutterTracking=false;gutterAnchor=QPersistentModelIndex();gutterTarget=QPersistentModelIndex();gutterPrevious.clear();
        if(!band.isEmpty()){const auto old=band;band={};viewport()->update(old);}
    }
protected:
    void mousePressEvent(QMouseEvent*event)override{
        doubleActivation.cancel();
        if(event->button()==Qt::LeftButton){
            clearBand();bandCancelled=false;tracking=selectionMode()==ExtendedSelection||selectionMode()==MultiSelection||selectionMode()==ContiguousSelection;cursor=event->position().toPoint();anchor=cursor+contentOffset();
            if(beginFileDrag){
                advanceDragGesture();clearDragTracking();dragPressed=true;dragConsumed=dragRevoked=false;
                const auto index=indexAt(cursor);const auto row=index.siblingAtColumn(0);
                if(event->modifiers()==Qt::NoModifier&&row.isValid()&&(model()->flags(row)&Qt::ItemIsDragEnabled)){
                    dragAnchor=row;dragOrigin=cursor;dragTracking=true;clearBand();
                    if(selectionModel()->isSelected(row))dragPrevious=selectionModel()->selection();
                }
            }
            if(tracking&&selectionBehavior()==SelectRows&&!indexAt(cursor).isValid()&&cursor.x()>=header()->length()-horizontalOffset()){
                const auto row=rowAtY(cursor.y());
                if(row.isValid()){
                    stopAutoScroll();gutterTracking=true;gutterAnchor=row;gutterPrevious=selectionModel()->selection();gutterModifiers=event->modifiers();
                    setFocus(Qt::MouseFocusReason);
                    if(!(gutterModifiers&(Qt::ControlModifier|Qt::ShiftModifier)))selectionModel()->clearSelection();
                    event->accept();return;
                }
            }
        }
        QTreeView::mousePressEvent(event);
    }
    void mouseDoubleClickEvent(QMouseEvent*event)override{
        if(MyfmPrimaryPointer::suppress(event)){doubleActivation.cancel();return;}
        // Only the file/Trash tree has this drag gesture. Usage and other
        // SelectionBandTree users keep their original native activation.
        if(!beginFileDrag){QTreeView::mouseDoubleClickEvent(event);return;}
        const QPersistentModelIndex hit(indexAt(event->position().toPoint()));
        mousePressEvent(event);
        if(dragPressed&&!dragRevoked&&hit.isValid()&&indexAt(event->position().toPoint())==hit)
            doubleActivation.arm(hit,*event);
    }
    void mouseMoveEvent(QMouseEvent*event)override{
        doubleActivation.observeMove(*event);
        if(bandCancelled){
            if(event->buttons().testFlag(Qt::LeftButton)){event->accept();return;}
            bandCancelled=false;
        }
        if(beginFileDrag){
            const bool left=event->buttons().testFlag(Qt::LeftButton);
            if(!left&&dragPressed){advanceDragGesture();dragPressed=dragConsumed=dragRevoked=false;clearDragTracking();}
            if(left&&dragConsumed){event->accept();return;}
            if(left&&dragTracking){
                if(!dragAnchor.isValid()){cancelDragGesture();event->accept();return;}
                if((event->position().toPoint()-dragOrigin).manhattanLength()<QApplication::startDragDistance()){event->accept();return;}
                dragTracking=false;dragConsumed=true;clearBand();
                if(!dragPrevious.isEmpty())selectionModel()->select(dragPrevious,QItemSelectionModel::ClearAndSelect);
                dragPrevious.clear();
                if(!selectionModel()->isSelected(dragAnchor))selectionModel()->select(dragAnchor,QItemSelectionModel::Select|QItemSelectionModel::Rows);
                admittedDragItem=MyfmDragAppearance::representative(*this,dragAnchor,dragThumbnail?dragThumbnail(dragAnchor):QPixmap());
                setState(QAbstractItemView::NoState);event->accept();beginFileDrag();return;
            }
        }
        if(tracking){
            if(!event->buttons().testFlag(Qt::LeftButton)){stopAutoScroll();clearBand();}
            else{
                cursor=event->position().toPoint();
                moved|=(cursor-(anchor-contentOffset())).manhattanLength()>=QApplication::startDragDistance();
            }
        }
        if(gutterTracking&&event->buttons().testFlag(Qt::LeftButton)){
            updateBand();selectGutterBand();
            // Qt's private auto-scroll also reapplies its own selection
            // after scrollContentsBy. That is correct for item-origin drags,
            // but would overwrite our valid gutter anchor with the invalid
            // pressedIndex. Drive only this gesture's scroll ourselves.
            updateGutterAutoScroll();
            event->accept();return;
        }
        QTreeView::mouseMoveEvent(event);
        updateBand();
    }
    void mouseReleaseEvent(QMouseEvent*event)override{
        if(event->button()==Qt::LeftButton){
            const bool gutter=std::exchange(gutterTracking,false);const auto endpoint=gutterTarget;clearBand();const bool cancelled=std::exchange(bandCancelled,false);if(beginFileDrag){
                advanceDragGesture();dragPressed=dragRevoked=false;clearDragTracking();
                if(dragConsumed){doubleActivation.cancel();dragConsumed=false;stopAutoScroll();setState(QAbstractItemView::NoState);event->accept();return;}
            }
            if(cancelled||gutter){doubleActivation.cancel();stopAutoScroll();setState(QAbstractItemView::NoState);if(gutter&&!cancelled&&endpoint.isValid()&&selectionModel())selectionModel()->setCurrentIndex(endpoint,QItemSelectionModel::NoUpdate);event->accept();return;}
        }
        QTreeView::mouseReleaseEvent(event);
        const auto activate=doubleActivation.release(*this,*event);
        if(activate.isValid()){emit doubleClicked(activate);return;}
    }
    void timerEvent(QTimerEvent*event)override{
        if(gutterScrollTimer.isActive()&&event->timerId()==gutterScrollTimer.timerId()){
            const int direction=gutterScrollDirection();if(!direction){gutterScrollTimer.stop();return;}
            auto*bar=verticalScrollBar();const int before=bar->value();bar->setValue(before+direction*qMax(1,bar->singleStep()));
            if(bar->value()==before)gutterScrollTimer.stop();
            return;
        }
        QTreeView::timerEvent(event);
    }
    void paintEvent(QPaintEvent*event)override{
        QTreeView::paintEvent(event);
        if(!band.isEmpty()){
            QPainter painter(viewport());auto fill=palette().color(QPalette::Highlight);
            fill.setAlpha(48);painter.fillRect(band,fill);
        }
    }
    void scrollContentsBy(int dx,int dy)override{
        const bool painting=!band.isEmpty();
        QTreeView::scrollContentsBy(dx,dy);
        if(tracking){updateBand();if(gutterTracking)selectGutterBand();}
        // Native scroll may copy painted viewport pixels, including the
        // previous band; erase that damage only during an active gesture.
        if(painting)viewport()->update();
    }
    bool viewportEvent(QEvent*event)override{
        if(event->type()==QEvent::UngrabMouse||event->type()==QEvent::Hide||event->type()==QEvent::WindowDeactivate)cancelBand();
        if(beginFileDrag&&(event->type()==QEvent::Hide||(!dragConsumed&&(event->type()==QEvent::UngrabMouse||event->type()==QEvent::WindowDeactivate))))cancelDragGesture();
        return QTreeView::viewportEvent(event);
    }
    void focusOutEvent(QFocusEvent*event)override{cancelBand();if(beginFileDrag&&!dragConsumed)cancelDragGesture();QTreeView::focusOutEvent(event);}
    void wheelEvent(QWheelEvent*event)override{doubleActivation.cancel();QTreeView::wheelEvent(event);}
    void keyPressEvent(QKeyEvent*event)override{doubleActivation.cancel();if(event->key()==Qt::Key_Escape&&(tracking||(beginFileDrag&&dragConsumed))){cancelDragGesture();event->accept();return;}QTreeView::keyPressEvent(event);}
public:
    explicit SelectionBandTree(QWidget*parent=nullptr):QTreeView(parent){}
    std::function<void()> beginFileDrag;
    std::function<QPixmap(const QModelIndex&)> dragThumbnail;
    quint64 dragGesture()const{return dragGesture_;}
    bool heldDrag(quint64 expected)const{return expected==dragGesture_&&dragPressed&&dragConsumed&&!dragRevoked&&(QApplication::mouseButtons()&Qt::LeftButton);}
    void cancelDragGesture(){doubleActivation.cancel();cancelBand();advanceDragGesture();clearDragTracking();dragRevoked=true;dragConsumed=dragPressed||dragConsumed;setState(QAbstractItemView::NoState);}
    Qt::DropAction exportVirtualItems(const char*type,const QByteArray&payload,qsizetype itemCount,const QList<QUrl>&urls={}){
        if(payload.isEmpty()||!heldDrag(dragGesture_))return Qt::IgnoreAction;
        auto*drag=new QDrag(this);auto*mime=new QMimeData;mime->setData(type,payload);if(!urls.isEmpty())mime->setUrls(urls);drag->setMimeData(mime);
        MyfmDragAppearance::apply(*drag,*this,admittedDragItem,itemCount);admittedDragItem={};
        setState(QAbstractItemView::NoState);return drag->exec(Qt::CopyAction,Qt::CopyAction);
    }
    void reset()override{cancelBand();if(beginFileDrag)cancelDragGesture();QTreeView::reset();}
};
