// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <smallthingz/widgets.hpp>
#include <smallthingz/sharp_style.hpp>
#include <QtWidgets>
#include <QPointer>
#include <functional>

namespace smallthingz::central {
// Desktop account presentation is deliberately native Qt: no procedural
// texture, mobile cards, fixed-width column or custom palette. The controller
// supplies immutable presentation values and owns all provider operations.
struct AccountDevice {
    QString id, name, platform, shortId;
    bool local = false, pending = false;
};

inline QVBoxLayout *accountPage(QWidget *page) {
    auto *box = new QVBoxLayout(page);
    const int gap = smallthingz::spacing(*page);
    box->setContentsMargins(2*gap,2*gap,2*gap,2*gap);
    box->setSpacing(2*gap);
    return box;
}
inline QLabel *accountLabel(QString value, QWidget *owner=nullptr) {
    auto *label = new QLabel(std::move(value), owner);
    label->setTextFormat(Qt::PlainText);
    return label;
}
inline QLabel *accountHeading(QString value, QWidget *owner=nullptr) {
    auto *label = accountLabel(std::move(value), owner);
    auto font = label->font(); font.setBold(true); label->setFont(font);
    return label;
}

class AccountRoster final : public QTreeWidget {
    void refreshIcon(QTreeWidgetItem *item){
        item->setIcon(0,smallthingz::systemIcon(*this,
            item->text(1).contains(QStringLiteral("android"),Qt::CaseInsensitive)
                ? QStringLiteral("phone") : QStringLiteral("computer"),QStyle::SP_ComputerIcon));
    }
protected:
    void changeEvent(QEvent *event)override{
        QTreeWidget::changeEvent(event);
        if(event->type()==QEvent::PaletteChange||event->type()==QEvent::ThemeChange||event->type()==QEvent::StyleChange)
            for(int i=0;i<topLevelItemCount();++i)refreshIcon(topLevelItem(i));
    }
public:
    explicit AccountRoster(QWidget *parent=nullptr):QTreeWidget(parent) {
        setObjectName(QStringLiteral("centeral-roster"));
        setAccessibleName(tr("Linked devices and link requests"));
        setHeaderLabels({tr("Device"),tr("Platform"),tr("Link")});
        setRootIsDecorated(false); setItemsExpandable(false); setUniformRowHeights(true);
        setSelectionMode(QAbstractItemView::SingleSelection);
        setSelectionBehavior(QAbstractItemView::SelectRows);
        setEditTriggers(QAbstractItemView::NoEditTriggers);
        setTextElideMode(Qt::ElideRight); setAlternatingRowColors(false);
        header()->setSectionResizeMode(QHeaderView::Interactive);
        header()->setStretchLastSection(false);
        header()->setSectionResizeMode(0,QHeaderView::Stretch);
        header()->resizeSection(1,112);
        header()->resizeSection(2,184);
        useSlimBars(*this,QStringLiteral("centeral-roster-scroll"));
    }
    void replace(const QList<AccountDevice> &devices, const QString &selection={}) {
        clear();
        for (const auto &device : devices) {
            auto *item = new QTreeWidgetItem(this);
            item->setText(0,device.name); item->setText(1,device.platform);
            const auto state = device.pending ? tr("Request · %1").arg(device.shortId)
                : device.local ? tr("This device") : tr("Linked");
            item->setText(2,state);
            item->setToolTip(0,device.name); item->setToolTip(2,state);
            item->setData(0,Qt::UserRole,device.id);
            item->setData(0,Qt::UserRole+1,device.local);
            item->setData(0,Qt::UserRole+2,device.pending);
            item->setData(0,Qt::UserRole+3,device.shortId);
            refreshIcon(item);
            if (!selection.isEmpty() && selection==device.id) setCurrentItem(item);
        }
        if (!currentItem() && topLevelItemCount()) setCurrentItem(topLevelItem(0));
    }
    AccountDevice selectedDevice() const {
        const auto *item = currentItem();
        if (!item || !item->isSelected()) return {};
        return {item->data(0,Qt::UserRole).toString(),item->text(0),item->text(1),
                item->data(0,Qt::UserRole+3).toString(),item->data(0,Qt::UserRole+1).toBool(),
                item->data(0,Qt::UserRole+2).toBool()};
    }
};

class AccountBrand final : public QWidget {
    QIcon icon_;
public:
    explicit AccountBrand(QIcon icon,QWidget *parent=nullptr):QWidget(parent),icon_(std::move(icon)) {
        setObjectName(QStringLiteral("centeral-brand"));setAccessibleName(tr("Application icon"));
        setSizePolicy(QSizePolicy::Fixed,QSizePolicy::Preferred);
    }
    const QIcon &icon()const{return icon_;}
    QSize sizeHint()const override{const auto size=qMax(20,fontMetrics().height()+4);return {size+8,size};}
protected:
    void paintEvent(QPaintEvent *)override{QPainter painter(this);icon_.paint(&painter,rect().adjusted(4,0,-4,0),Qt::AlignCenter);}
    void changeEvent(QEvent *event)override{QWidget::changeEvent(event);if(event->type()==QEvent::FontChange||event->type()==QEvent::StyleChange)updateGeometry();}
};

class AccountFrame : public QMainWindow {
    QToolBar *toolbar_;
    QStackedWidget *pages_;
    QProgressBar *progress_;
    QList<QPair<QPointer<QAbstractButton>,bool>> controls_;
    bool pending_=false;
    void restoreControls(){for(const auto &entry:controls_)if(entry.first)entry.first->setEnabled(entry.second);controls_.clear();}
    void disableControls(){for(auto *button:pages_->currentWidget()->findChildren<QAbstractButton*>()){controls_.append({button,button->isEnabled()});button->setEnabled(false);}}
public:
    explicit AccountFrame(QWidget *parent=nullptr):QMainWindow(parent) {
        toolbar_=addToolBar(tr("Account")); toolbar_->setObjectName(QStringLiteral("centeral-toolbar"));
        toolbar_->setMovable(false); toolbar_->setFloatable(false);
        toolbar_->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
        pages_=new QStackedWidget(this); setCentralWidget(pages_);
        progress_=new QProgressBar(this); progress_->setObjectName(QStringLiteral("centeral-busy"));
        progress_->setRange(0,0);progress_->setTextVisible(false);
        progress_->setAccessibleName(tr("Account operation in progress"));
        progress_->setMaximumWidth(110); progress_->hide();
        statusBar()->setSizeGripEnabled(false);statusBar()->addPermanentWidget(progress_);
    }
    QToolBar &accountToolbar() const { return *toolbar_; }
    void addBrand(const QIcon &icon){toolbar_->addWidget(new AccountBrand(icon,toolbar_));}
    QAction *addAccountAction(const QString &label,const QString &theme,QStyle::StandardPixmap fallback,
                              std::function<void()> callback){
        auto *button=new smallthingz::IconButton(label,theme,fallback,toolbar_);
        button->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
        auto *action=toolbar_->addWidget(button);action->setText(label);
        connect(button,&QToolButton::clicked,action,&QAction::trigger);
        connect(action,&QAction::triggered,this,std::move(callback));
        return action;
    }
    void addPage(QWidget *page) { pages_->addWidget(page); }
    void showPage(QWidget *page) { restoreControls(); pages_->setCurrentWidget(page); if(pending_)disableControls(); }
    bool operationPending()const{return pending_;}
    void operation(bool busy,const QString &message={}) {
        if(pending_!=busy){restoreControls();pending_=busy;if(busy)disableControls();}
        toolbar_->setEnabled(!busy);
        progress_->setVisible(busy);
        statusBar()->showMessage(message);
    }
    void message(const QString &text) { statusBar()->showMessage(text); }
};
}
