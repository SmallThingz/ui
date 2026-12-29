#include "../file_row_selection.hpp"
#include <QApplication>
#include <QListView>
#include <QStandardItemModel>
#include <cassert>
#include <cstdio>
int main(int argc,char**argv){QApplication app(argc,argv);QStandardItemModel model(17,3);QListView view;view.setModel(&model);view.setSelectionMode(QAbstractItemView::ExtendedSelection);view.show();
 view.selectAll();const auto cells=view.selectionModel()->selectedIndexes();const auto rows=MyfmFileRows::canonical(cells);assert(cells.size()==51&&rows&&rows->size()==17);
 for(int i=0;i<17;++i)assert(rows->at(i)==model.index(i,0));
 view.selectionModel()->clearSelection();view.selectionModel()->select(model.index(4,1),QItemSelectionModel::Select);view.selectionModel()->select(model.index(4,2),QItemSelectionModel::Select);view.selectionModel()->select(model.index(2,0),QItemSelectionModel::Select);
 const auto mixed=MyfmFileRows::selected(view.selectionModel());assert(mixed&&mixed->size()==2&&mixed->at(0)==model.index(2,0)&&mixed->at(1)==model.index(4,0));
 assert(!MyfmFileRows::canonical({QModelIndex{}}));std::puts("NATIVE FILE ROW SELECTION PASS Qt selectAll 51 cells -> 17 exact rows, mixed columns deduplicated, invalid rejected");}
