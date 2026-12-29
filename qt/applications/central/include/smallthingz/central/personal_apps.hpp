// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <smallthingz/central/account.hpp>

namespace smallthingz::central {
struct AppDataItem { QString displayName,kind; };
struct AppDataSummary { QString id,displayName; QList<AppDataItem> items; };

// Read-only metadata presentation. A stored item is not evidence that any
// particular linked device has received its latest bytes.
class PersonalAppsRoster final : public QTreeWidget {
public:
    explicit PersonalAppsRoster(QWidget *parent=nullptr):QTreeWidget(parent) {
        setObjectName(QStringLiteral("centeral-personal-apps"));
        setAccessibleName(tr("Personal app data"));
        setHeaderLabels({tr("App or data"),tr("Type")});
        setUniformRowHeights(true);setTextElideMode(Qt::ElideRight);
        header()->setSectionResizeMode(0,QHeaderView::Stretch);
        header()->setSectionResizeMode(1,QHeaderView::ResizeToContents);
        useSlimBars(*this,QStringLiteral("centeral-apps-scroll"));
    }
    void replace(const QList<AppDataSummary> &inventory) {
        clear();
        for(const auto &app:inventory) {
            const int count=app.items.size();
            auto *item=new QTreeWidgetItem(this,{app.displayName,count==1?tr("1 item"):tr("%1 items").arg(count)});
            item->setToolTip(0,app.id);item->setData(0,Qt::UserRole,app.id);
            for(const auto &entry:app.items) {
                const auto kind=entry.kind;
                const QString type=kind=="key_value"?tr("Database"):kind=="append_only_log"?tr("Log"):
                    kind=="hyperdrive"||kind=="blob_store"?tr("App data"):tr("Data");
                new QTreeWidgetItem(item,{entry.displayName,type});
            }
        }
    }
};
}
