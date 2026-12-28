#include "../trash_refresh_selection.hpp"
#include <QApplication>
#include <QStandardItemModel>
#include <QHeaderView>
#include <cassert>
#include <cstdio>

static constexpr int Stored=Qt::UserRole+1,Payload=Stored+1,Info=Payload+1;
static constexpr TrashRefreshSelection::Roles roles{Stored,Payload,Info};
static QString name(int n){return QStringLiteral("item-%1").arg(n,3,10,QChar('0'));}
static void append(QStandardItemModel&model,int n,QString payload={},QString info={}){
    auto*a=new QStandardItem(n==21||n==23?QStringLiteral("equal label"):name(n));
    a->setData("/fixture/"+name(n),Stored);a->setData(payload.isEmpty()?"payload-"+name(n):payload,Payload);a->setData(info.isEmpty()?"info-"+name(n):info,Info);
    model.appendRow({a,new QStandardItem("wide original location"),new QStandardItem("date")});
}
static QModelIndex find(QStandardItemModel&model,int n,int column=0){const auto matches=model.match(model.index(0,0),Stored,"/fixture/"+name(n),1,Qt::MatchExactly);assert(!matches.isEmpty());return matches.first().siblingAtColumn(column);}
static QStringList picked(QTreeView&view){QStringList out;for(const auto&i:view.selectionModel()->selectedRows())out<<i.data(Stored).toString();out.sort();return out;}
static QString top(QTreeView&view){return view.indexAt({1,1}).siblingAtColumn(0).data(Stored).toString();}
int main(int argc,char**argv){
    QApplication app(argc,argv);QTreeView view;QStandardItemModel model;model.setColumnCount(3);view.setModel(&model);view.setRootIsDecorated(false);view.setUniformRowHeights(true);view.setSelectionMode(QAbstractItemView::ExtendedSelection);view.setSelectionBehavior(QAbstractItemView::SelectRows);view.setHorizontalScrollMode(QAbstractItemView::ScrollPerPixel);view.header()->setStretchLastSection(false);for(int col=0;col<3;++col)view.header()->resizeSection(col,240);view.resize(380,240);
    for(int n=1;n<=80;++n)append(model,n);view.show();app.processEvents();
    auto*sel=view.selectionModel();for(int n:{21,22,40})sel->select(find(model,n),QItemSelectionModel::Select|QItemSelectionModel::Rows);sel->setCurrentIndex(find(model,22,2),QItemSelectionModel::NoUpdate);view.scrollTo(find(model,20),QAbstractItemView::PositionAtTop);view.horizontalScrollBar()->setValue(100);app.processEvents();assert(top(view)=="/fixture/item-020");
    auto state=TrashRefreshSelection::capture(&view,roles);model.removeRows(0,model.rowCount());for(int n=0;n<=80;++n)append(model,n,n==22?"replacement-payload":QString(),n==40?"replacement-info":QString());state.restore(&view);app.processEvents();
    assert(picked(view)==QStringList{"/fixture/item-021"});assert(!sel->currentIndex().isValid());assert(top(view)=="/fixture/item-020");assert(view.horizontalScrollBar()->value()==100);
    // Current may be distinct from selection; preserve its exact column,
    // plus a per-pixel top offset and multiple nonadjacent selections.
    sel->select(find(model,23),QItemSelectionModel::Select|QItemSelectionModel::Rows);sel->setCurrentIndex(find(model,24,2),QItemSelectionModel::NoUpdate);view.setVerticalScrollMode(QAbstractItemView::ScrollPerPixel);view.scrollTo(find(model,20),QAbstractItemView::PositionAtTop);view.verticalScrollBar()->setValue(view.verticalScrollBar()->value()+3);app.processEvents();const int offset=view.visualRect(find(model,20)).top();assert(offset==-3);
    auto pixels=TrashRefreshSelection::capture(&view,roles);model.removeRows(0,model.rowCount());append(model,-1);for(int n=0;n<=80;++n)append(model,n,n==22?"replacement-payload":QString(),n==40?"replacement-info":QString());pixels.restore(&view);app.processEvents();
    assert((picked(view)==QStringList{"/fixture/item-021","/fixture/item-023"}));assert(sel->currentIndex()==find(model,24,2));assert(view.visualRect(find(model,20)).top()==offset);
    // Same stored path with duplicate complete receipts is ambiguous; no
    // selected entry is transferred to either duplicate or an equal label.
    auto duplicate=TrashRefreshSelection::capture(&view,roles);model.removeRows(0,model.rowCount());for(int n=0;n<=80;++n)append(model,n);append(model,21);duplicate.restore(&view);app.processEvents();assert(picked(view)==QStringList{"/fixture/item-023"});
    // Qt selectedRows(0) ignores a row selected only in column zero. The
    // real transfer path accepts exactly those indexes, so retain both.
    sel->clear();sel->select(find(model,23),QItemSelectionModel::Select);sel->select(find(model,24),QItemSelectionModel::Select);sel->setCurrentIndex(find(model,23),QItemSelectionModel::NoUpdate);assert(sel->selectedRows(0).isEmpty());
    auto partial=TrashRefreshSelection::capture(&view,roles);model.removeRows(0,model.rowCount());for(int n=0;n<=80;++n)append(model,n);partial.restore(&view);app.processEvents();assert((picked(view)==QStringList{"/fixture/item-023","/fixture/item-024"}));
    puts("TRASH_REFRESH_RECEIPT_SELECTION_PASS multi,current-column,scroll-items,pixels,payload/info replacement,duplicate receipt,partial column-zero selections");
}
