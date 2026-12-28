#pragma once
#include <algorithm>
#include <QAbstractItemView>
#include <QHash>
#include <QItemSelectionModel>
#include <QScrollBar>
#include <QTreeView>

// A same-route refresh replaces every row. Retain only complete exact
// Trash receipts, not displayed names, row numbers, or paths alone. Capture
// immediately before replacement so a newer click made during the scan wins.
class TrashRefreshSelection final {
public:
    struct Roles {int stored,payload,info;};
    static TrashRefreshSelection capture(QTreeView*view,Roles roles){
        TrashRefreshSelection state;state.roles_=roles;
        auto*selection=view->selectionModel();
        // Transfer admission uses selected column-zero entries. Some
        // built-in selection paths mark only that column, so selectedRows()
        // would silently drop them. Walk compact ranges, not every cell.
        for(const auto&range:selection->selection())if(range.left()==0){
            for(int row=range.top();row<=range.bottom();++row)state.retain(view->model()->index(row,0,range.parent()),true);
        }
        const auto current=selection->currentIndex();
        state.current_=state.retain(current.siblingAtColumn(0),selection->isSelected(current));
        state.currentColumn_=current.column();
        // The top visible row is the scroll anchor, even if a new entry
        // sorts ahead of it or the user has horizontally scrolled.
        const auto top=view->indexAt(QPoint(1,1)).siblingAtColumn(0);
        state.top_=state.retain(top,selection->isSelected(top));
        state.topOffset_=top.isValid()?view->visualRect(top).top():0;
        state.vertical_=view->verticalScrollBar()->value();state.horizontal_=view->horizontalScrollBar()->value();
        return state;
    }
    // Call only after the replacement model is sorted and while the same
    // tab/route still owns this view. No delayed callback can select a
    // later tab or a subsequently substituted object.
    void restore(QTreeView*view){
        auto*model=view->model();auto*selection=view->selectionModel();
        if(!entries_.isEmpty())for(int i=0;i<model->rowCount();++i){
            const auto index=model->index(i,0);auto found=entries_.find(index.data(roles_.stored).toString());
            if(found==entries_.end())continue;
            // Ignore changed receipts and ambiguous duplicate paths. Only
            // the exact selected/current/scroll objects require identity work.
            if(found->row!=-1||found->payload!=index.data(roles_.payload).toString()||found->info!=index.data(roles_.info).toString())found->row=-2;
            else found->row=i;
        }
        const auto row=[&](const QString&key){const auto found=entries_.constFind(key);return found==entries_.cend()?-1:found->row;};
        QVector<int> rows;rows.reserve(entries_.size());
        for(auto i=entries_.cbegin();i!=entries_.cend();++i)if(i->selected&&i->row>=0)rows.append(i->row);
        std::sort(rows.begin(),rows.end());QItemSelection ranges;
        for(qsizetype i=0;i<rows.size();){int lo=rows[i],hi=lo;while(++i<rows.size()&&rows[i]==hi+1)hi=rows[i];ranges.select(model->index(lo,0),model->index(hi,0));}
        selection->select(ranges,QItemSelectionModel::ClearAndSelect|QItemSelectionModel::Rows);
        const int current=row(current_);
        if(current>=0&&currentColumn_>=0&&currentColumn_<model->columnCount())selection->setCurrentIndex(model->index(current,currentColumn_),QItemSelectionModel::NoUpdate);
        else selection->clearCurrentIndex();
        const int top=row(top_);
        if(top>=0){view->scrollTo(model->index(top,0),QAbstractItemView::PositionAtTop);if(view->verticalScrollMode()==QAbstractItemView::ScrollPerPixel)view->verticalScrollBar()->setValue(view->verticalScrollBar()->value()-topOffset_);}
        else view->verticalScrollBar()->setValue(vertical_);
        view->horizontalScrollBar()->setValue(horizontal_);
    }
private:
    struct Receipt {QString payload,info;int row=-1;bool selected=false;};
    QString retain(const QModelIndex&i,bool selected){
        if(!i.isValid())return {};
        const auto stored=i.data(roles_.stored).toString(),payload=i.data(roles_.payload).toString(),info=i.data(roles_.info).toString();
        if(stored.isEmpty()||payload.isEmpty()||info.isEmpty())return {};
        auto existing=entries_.find(stored);
        if(existing==entries_.end())entries_.insert(stored,{payload,info,-1,selected});
        else if(existing->payload==payload&&existing->info==info)existing->selected|=selected;
        else existing->row=-2; // contradictory old path receipts also fail closed
        return stored;
    }
    Roles roles_{};
    QHash<QString,Receipt> entries_;
    QString current_,top_;
    int currentColumn_=-1,vertical_=0,horizontal_=0,topOffset_=0;
};
