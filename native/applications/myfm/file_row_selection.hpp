#pragma once
#include <QItemSelectionModel>
#include <QSet>
#include <algorithm>
#include <optional>

namespace MyfmFileRows {
// A file is a model row, never a metadata cell. QListView Ctrl+A can
// select every column of its backing table despite displaying column 0.
// Resolve each selected cell to one canonical file identity; an invalid
// cell is not an excuse to silently drop part of the user's selection.
inline std::optional<QModelIndexList> canonical(const QModelIndexList&indexes){
    QModelIndexList rows;QSet<QModelIndex> seen;rows.reserve(indexes.size());
    for(const auto&index:indexes){
        if(!index.isValid())return std::nullopt;
        const auto row=index.siblingAtColumn(0);
        if(!row.isValid())return std::nullopt;
        if(!seen.contains(row)){seen.insert(row);rows.append(row);}
    }
    if(!rows.isEmpty()&&std::all_of(rows.cbegin(),rows.cend(),[&](const auto&i){return i.model()==rows.first().model()&&i.parent()==rows.first().parent();}))
        std::sort(rows.begin(),rows.end(),[](const auto&a,const auto&b){return a.row()<b.row();});
    return rows;
}
inline std::optional<QModelIndexList> selected(const QItemSelectionModel*selection){
    return selection?canonical(selection->selectedIndexes()):std::nullopt;
}
}
