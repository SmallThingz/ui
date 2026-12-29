#pragma once
#include "selection_band.hpp"
#include "context_anchor_menu.hpp"
#include "thin_scroll.hpp"
#include "compact_switch.hpp"
#include "usage_session.hpp"
#include <algorithm>
#include <optional>
#include <utility>
#include <QBitArray>

class UsageRows final:public QAbstractTableModel{
public:
 struct Row{quint64 node=0,allocated=0,apparent=0,items=0,errors=0;QString name;bool dir=false,done=false,safe=false,excluded=false;};
 explicit UsageRows(QObject*p):QAbstractTableModel(p){}
 int rowCount(const QModelIndex&p={})const override{return p.isValid()?0:rows.size();}
 int columnCount(const QModelIndex&p={})const override{return p.isValid()?0:5;}
 QVariant headerData(int c,Qt::Orientation o,int role)const override{if(o==Qt::Horizontal&&role==Qt::DisplayRole)return QStringList{"Name","Size","Share","Items","Errors"}.value(c);return {};}
 quint64 total()const{return apparentMode?apparentTotal:allocatedTotal;}
 const Row*at(int i)const{return i>=0&&i<rows.size()?&rows[i]:nullptr;}
 QModelIndex byToken(quint64 token,int column=0)const{auto i=indices.constFind(token);return i==indices.cend()?QModelIndex():index(*i,column);}
 quint64 amount(const Row&r)const{return apparentMode?r.apparent:r.allocated;}
 QVariant data(const QModelIndex&i,int role)const override{
  if(!i.isValid())return {};const auto*r=at(i.row());if(!r)return {};const auto n=amount(*r);const int c=i.column();
  if(role==Qt::DecorationRole&&c==0)return r->dir?compactIcon("folder"):mimeIcon(QMimeDatabase().mimeTypeForFile(r->name,QMimeDatabase::MatchExtension));
  if(role==Qt::DecorationRole&&c==4&&r->errors)return compactIcon("dialog-warning");
  if(role==Qt::ToolTipRole&&r->errors){auto detail=diagnostics.value(r->node);auto text=QStringLiteral("%1 unread or incomplete entries; %2.").arg(QLocale().toString(r->errors),r->done?QStringLiteral("size is the known lower bound"):QStringLiteral("scan still in progress"));if(!detail.isEmpty())text+=QStringLiteral("\n")+detail;return QStringLiteral("<qt>")+text.toHtmlEscaped().replace('\n',"<br>")+QStringLiteral("</qt>");}
  if(role==Qt::UserRole){switch(c){case 0:return r->name;case 1:return QVariant::fromValue(n);case 2:return total()?double(n)/double(total()):0.;case 3:return QVariant::fromValue(r->items);case 4:return QVariant::fromValue(r->errors);}}
  if(role==Qt::ForegroundRole&&r->excluded)return QBrush(QApplication::palette().color(QPalette::PlaceholderText));
  if(role==Qt::TextAlignmentRole&&c!=0)return int(Qt::AlignRight|Qt::AlignVCenter);
  if(role!=Qt::DisplayRole)return {};
  switch(c){case 0:return r->name;case 1:return r->excluded?QStringLiteral("Other filesystem"):(r->errors?(r->done?QStringLiteral("≥ "):QStringLiteral("≈ ")):QString())+QLocale().formattedDataSize(n);case 2:return total()?QString::number(100.*double(n)/double(total()),'f',1)+"%":QStringLiteral("0%");case 3:return QLocale().toString(r->items);case 4:return r->errors?QLocale().toString(r->errors):QString();default:return {};}
 }
 void reset(bool trim=false){beginResetModel();if(trim&&rows.capacity()>8192){QVector<Row>().swap(rows);QHash<quint64,int>().swap(indices);}else{rows.clear();indices.clear();}allocatedTotal=apparentTotal=0;diagnostics.clear();endResetModel();}
 void setDiagnostics(const QJsonArray&details){QHash<quint64,QString> next;for(const auto&v:details){const auto o=v.toObject();const auto node=o.value("node").toInteger(0);const auto message=o.value("message").toString();if(node>0&&!message.isEmpty())next.insert(quint64(node),message);}if(next==diagnostics)return;diagnostics.swap(next);if(rowCount())emit dataChanged(index(0,0),index(rowCount()-1,4),{Qt::ToolTipRole});}
 void setApparent(bool value){if(apparentMode==value)return;apparentMode=value;if(rowCount())emit dataChanged(index(0,1),index(rowCount()-1,2));}
 void apply(QVector<Row>&changes){
  if(changes.isEmpty())return;added.clear();int first=rows.size(),last=-1;const auto oldTotal=total();
  for(auto&r:changes){auto existing=indices.constFind(r.node);if(existing==indices.cend()){indices.insert(r.node,rows.size()+added.size());allocatedTotal+=r.allocated;apparentTotal+=r.apparent;added.append(std::move(r));continue;}const int i=*existing;auto&old=i<rows.size()?rows[i]:added[i-rows.size()];allocatedTotal-=old.allocated;apparentTotal-=old.apparent;allocatedTotal+=r.allocated;apparentTotal+=r.apparent;old=std::move(r);if(i<rows.size()){first=qMin(first,i);last=qMax(last,i);}}
  if(!added.isEmpty()){const int start=rows.size();beginInsertRows({},start,start+added.size()-1);for(auto&r:added)rows.append(std::move(r));added.clear();endInsertRows();}
  if(last>=first)emit dataChanged(index(first,0),index(last,4));if(oldTotal!=total()&&rowCount())emit dataChanged(index(0,2),index(rowCount()-1,2),{Qt::DisplayRole,Qt::UserRole});
 }
 void remove(quint64 node){auto found=indices.find(node);if(found==indices.end())return;const int i=*found;diagnostics.remove(node);beginRemoveRows({},i,i);allocatedTotal-=rows[i].allocated;apparentTotal-=rows[i].apparent;rows.removeAt(i);indices.erase(found);for(int j=i;j<rows.size();++j)indices[rows[j].node]=j;endRemoveRows();if(rowCount())emit dataChanged(index(0,2),index(rowCount()-1,2),{Qt::DisplayRole,Qt::UserRole});}
private:
 QVector<Row> rows,added;QHash<quint64,int> indices;QHash<quint64,QString> diagnostics;quint64 allocatedTotal=0,apparentTotal=0;bool apparentMode=false;
};
class UsagePercent final:public QStyledItemDelegate{
public:using QStyledItemDelegate::QStyledItemDelegate;
 void paint(QPainter*p,const QStyleOptionViewItem&o,const QModelIndex&i)const override{auto opt=o;initStyleOption(&opt,i);const auto*style=o.widget?o.widget->style():QApplication::style();if(i.column()!=2){drawSharpItem(p,opt,style,o.widget);return;}opt.text.clear();drawSharpItem(p,opt,style,o.widget);p->save();auto bar=o.rect.adjusted(7,6,-7,-6);if(bar.isEmpty()){p->setClipRect(o.rect,Qt::IntersectClip);p->setPen(o.state&QStyle::State_Selected?o.palette.highlightedText().color():o.palette.text().color());p->drawText(o.rect,Qt::AlignCenter,i.data().toString());p->restore();return;}auto ratio=qBound(0.,i.data(Qt::UserRole).toDouble(),1.);auto bg=o.palette.mid().color();bg.setAlpha(90);p->fillRect(bar,bg);auto fill=bar;fill.setWidth(qRound(bar.width()*ratio));auto color=o.palette.highlight().color();color.setAlpha(170);p->fillRect(fill,color);p->setPen(o.state&QStyle::State_Selected?o.palette.highlightedText().color():o.palette.text().color());p->drawText(bar,Qt::AlignCenter,i.data().toString());p->restore();}
};
class UsagePanel final:public QWidget{
public:
 std::function<void(QString)> navigateRequested;
 std::function<void(QString,QString)> locationResolved;
 std::function<void()> chooseRequested;
 std::function<void(QStringList,bool)> deleteRequested;
 std::function<void(QString)> openFileTabRequested;
 explicit UsagePanel(UsageSession*session,QWidget*parent=nullptr):QWidget(parent),session(session){
  id=session->attach([this](QJsonObject msg){accept(std::move(msg));});
  auto*l=new QVBoxLayout(this);l->setContentsMargins(0,0,0,0);l->setSpacing(0);auto*bar=new QWidget;auto*controls=new QHBoxLayout(bar);controls->setContentsMargins(8,4,8,4);controls->setSpacing(5);
  pause=button("media-playback-pause","Pause scan");stop=button("media-playback-stop","Stop scan");pause->setObjectName("usagePause");stop->setObjectName("usageStop");auto*refresh=button("view-refresh","Refresh analysis");controls->addWidget(pause);controls->addWidget(stop);controls->addWidget(refresh);mode=new QComboBox;mode->setObjectName("usageScope");mode->addItems({"This filesystem","Include mounted folders"});mode->setToolTip("Filesystem scope");controls->addWidget(mode);auto*apparent=new CompactSwitch("Apparent size");apparent->setObjectName("usageApparent");controls->addWidget(apparent);controls->addStretch();summary=new QLabel("Choose a location");summary->setObjectName("usageSummary");controls->addWidget(summary);l->addWidget(bar);
  pages=new QStackedWidget;auto*empty=new QWidget;auto*el=new QVBoxLayout(empty);el->addStretch();auto*title=new QLabel("Disk usage");auto font=title->font();font.setPointSizeF(font.pointSizeF()+3);font.setBold(true);title->setFont(font);title->setAlignment(Qt::AlignHCenter);el->addWidget(title);auto*hint=new QLabel("Choose a folder or drive from Places");hint->setAlignment(Qt::AlignHCenter);el->addWidget(hint);auto*choose=new QPushButton(themed("folder-open"),"Choose Folder…");el->addWidget(choose,0,Qt::AlignHCenter);el->addStretch();pages->addWidget(empty);
  table=new SelectionBandTree;ThinScrollStyle::install(table);table->setObjectName("usageTree");table->setRootIsDecorated(false);table->setUniformRowHeights(true);table->setSelectionBehavior(QAbstractItemView::SelectRows);table->setSelectionMode(QAbstractItemView::ExtendedSelection);table->setSortingEnabled(true);table->setEditTriggers(QAbstractItemView::NoEditTriggers);table->setContextMenuPolicy(Qt::CustomContextMenu);table->setItemDelegate(new UsagePercent(table));model=new UsageRows(table);proxy=new QSortFilterProxyModel(table);proxy->setSourceModel(model);proxy->setSortRole(Qt::UserRole);proxy->setSortCaseSensitivity(Qt::CaseInsensitive);table->setModel(proxy);table->header()->setStretchLastSection(false);table->header()->setSectionResizeMode(QHeaderView::Interactive);table->setHorizontalScrollMode(QAbstractItemView::ScrollPerPixel);table->setColumnWidth(0,280);table->setColumnWidth(1,125);table->setColumnWidth(2,170);table->setColumnWidth(3,100);table->setColumnWidth(4,80);table->sortByColumn(1,Qt::DescendingOrder);
  for(auto*object:QList<QObject*>{table,table->viewport(),table->verticalScrollBar(),table->horizontalScrollBar(),table->header(),table->header()->viewport(),pause,stop,mode,refresh,apparent})object->installEventFilter(this);
  pages->addWidget(table);l->addWidget(pages,1);
  flushTimer.setSingleShot(true);flushTimer.setInterval(45);connect(&flushTimer,&QTimer::timeout,this,[this]{flush();});
  connect(choose,&QPushButton::clicked,this,[this]{if(chooseRequested)chooseRequested();});connect(pause,&QToolButton::clicked,this,[this]{if(path.isEmpty())return;this->session->action(id,status=="scanning"?"pause":"resume");});connect(stop,&QToolButton::clicked,this,[this]{if(!path.isEmpty())this->session->action(id,"stop");});connect(refresh,&QToolButton::clicked,this,[this]{if(!path.isEmpty())subscribe(true);});connect(mode,&QComboBox::currentIndexChanged,this,[this]{if(!path.isEmpty())subscribe(false);});connect(apparent,&QCheckBox::toggled,this,[this](bool checked){model->setApparent(checked);updateSummary();});
  connect(table,&QAbstractItemView::doubleClicked,this,[this](QModelIndex i){const auto*r=model->at(proxy->mapToSource(i).row());if(r&&r->dir&&r->safe&&navigateRequested)navigateRequested(QDir(path).filePath(r->name));});connect(table,&QWidget::customContextMenuRequested,this,[this](QPoint point){context(point);});updateSummary();
 }
 ~UsagePanel()override{retire();}
 void setWindowExposed(bool exposed){windowExposed=exposed;syncProjection();}
 void retire(){if(retired)return;retired=true;refreshSelection.reset();rootReceipt.reset();projectionExposed=false;if(activeMenu)activeMenu->close();flushTimer.stop();if(session)session->detach(id);}
 QAbstractItemView*view()const{return table;}
 bool liveProjection()const{return proxy->sourceModel()==model;}
 QString location()const{return path;}
 bool partitionOnly()const{return mode->currentIndex()==0;}
 QStringList selection()const{QStringList paths;for(const auto&i:table->selectionModel()->selectedRows()){auto*r=model->at(proxy->mapToSource(i).row());if(!r||!r->safe||r->excluded)return {};paths<<QDir(path).filePath(r->name);}return paths;}
 void showPath(QString p,bool force=false){if(retired||p.isEmpty())return;p=QDir::cleanPath(p);if(path==p&&!force)return;const bool changed=path!=p;path=p;pages->setCurrentWidget(table);subscribe(force,changed);}
 void setPartitionOnly(bool value){QSignalBlocker block(mode);mode->setCurrentIndex(value?0:1);}
protected:
 void showEvent(QShowEvent*e)override{QWidget::showEvent(e);syncProjection();}
 void hideEvent(QHideEvent*e)override{QWidget::hideEvent(e);syncProjection();}
 bool eventFilter(QObject*object,QEvent*event)override{
  if(refreshSelection){switch(event->type()){
   case QEvent::MouseButtonPress:case QEvent::MouseButtonDblClick:case QEvent::Wheel:case QEvent::KeyPress:case QEvent::ShortcutOverride:case QEvent::TouchBegin:
    // Do not let deferred worker rows override a new actual interaction.
    // Programmatic model resets and scrollbar changes are not input events.
    refreshSelection.reset();break;
   default:break;
  }}
  if((object==table||object==table->viewport())&&event->type()==QEvent::KeyPress&&liveProjection()){
   auto*key=static_cast<QKeyEvent*>(event);const auto modifiers=key->modifiers();
   if(modifiers==Qt::NoModifier||modifiers==Qt::KeypadModifier){
    if(key->key()==Qt::Key_Left){QDir parent(path);if(parent.cdUp()&&navigateRequested)navigateRequested(parent.absolutePath());key->accept();return true;}
    if(key->key()==Qt::Key_Return||key->key()==Qt::Key_Enter||key->key()==Qt::Key_Right){
     const auto selected=table->selectionModel()->selectedRows();
     if(selected.size()==1){const auto*r=model->at(proxy->mapToSource(selected.first()).row());if(r&&r->dir&&r->safe&&navigateRequested)navigateRequested(QDir(path).filePath(r->name));}
     key->accept();return true;
    }
   }
  }
  return QWidget::eventFilter(object,event);
 }
private:
 struct RootReceipt{quint64 worker=0,token=0,dev=0,ino=0;bool operator==(const RootReceipt&)const=default;};
 struct RefreshSelection{
  RootReceipt root;QString path;quint64 request=0,current=0,anchor=0;int currentColumn=0,anchorOffset=0,vertical=0,horizontal=0;
  QVector<quint64> selected;QBitArray found;qsizetype remaining=0;bool admitted=false,currentDone=false,scrollDone=false,deferredProjection=false;
 };
 std::optional<RootReceipt> rootReceipt;
 std::optional<RefreshSelection> refreshSelection;
 static std::optional<quint64> decimal(const QJsonObject&o,const char*name){
  const auto v=o.value(QLatin1String(name));if(!v.isString())return {};
  bool ok=false;auto n=v.toString().toULongLong(&ok);return ok&&QString::number(n)==v.toString()?std::optional<quint64>(n):std::nullopt;
 }
 static std::optional<RootReceipt> receipt(const QJsonObject&o){
  auto worker=decimal(o,"worker_generation"),root=decimal(o,"root_token"),dev=decimal(o,"root_dev"),ino=decimal(o,"root_ino");
  if(!worker||!*worker||!root||!*root||!dev||!ino)return {};
  return RootReceipt{*worker,*root,*dev,*ino};
 }
 quint64 tokenAt(const QModelIndex&i)const{if(!liveProjection())return 0;const auto*r=model->at(proxy->mapToSource(i).row());return r?r->node:0;}
 QModelIndex tokenIndex(quint64 token,int column=0)const{return liveProjection()?proxy->mapFromSource(model->byToken(token,column)):QModelIndex();}
 void rememberRefresh(bool force,bool changed){
  refreshSelection.reset();if(!force||changed||!rootReceipt||!epoch||!liveProjection())return;
  RefreshSelection state;state.root=*rootReceipt;state.path=path;state.request=request+1;
  auto*selection=table->selectionModel();auto current=table->currentIndex();state.current=tokenAt(current);state.currentColumn=qMax(0,current.column());
  // Store one compact exact token per selected row, not a QModelIndex or
  // filename, and do not expand all selected columns on a large view.
  for(const auto&range:selection->selection())if(range.left()==0){
   for(int row=range.top();row<=range.bottom();++row){auto token=tokenAt(proxy->index(row,0));if(token)state.selected.append(token);}
  }
  std::sort(state.selected.begin(),state.selected.end());state.selected.erase(std::unique(state.selected.begin(),state.selected.end()),state.selected.end());
  state.found=QBitArray(state.selected.size());state.remaining=state.selected.size();state.currentDone=!state.current;
  auto anchor=table->indexAt(QPoint(1,1));state.anchor=tokenAt(anchor);if(anchor.isValid())state.anchorOffset=qMax(0,-table->visualRect(anchor).top());
  state.vertical=table->verticalScrollBar()->value();state.horizontal=table->horizontalScrollBar()->value();
  if(state.selected.isEmpty()&&!state.current&&!state.vertical&&!state.horizontal)return;
  refreshSelection=std::move(state);
 }
 QVector<quint64> arrivingSelection()const{
  QVector<quint64> result;if(!refreshSelection||!refreshSelection->admitted||!refreshSelection->remaining||!liveProjection())return result;
  const auto&state=*refreshSelection;
  for(const auto&row:pending){auto i=std::lower_bound(state.selected.cbegin(),state.selected.cend(),row.node);
   if(i!=state.selected.cend()&&*i==row.node&&!state.found.testBit(i-state.selected.cbegin()))result.append(row.node);
  }return result;
 }
 void restoreRefresh(const QVector<quint64>&arrived={},bool terminal=false){
  if(!refreshSelection||!refreshSelection->admitted)return;
  auto&state=*refreshSelection;if(!rootReceipt||state.root!=*rootReceipt||state.path!=path||state.request!=request){refreshSelection.reset();return;}
  // MyFM may temporarily project its last completed read-only snapshot
  // through the same proxy while live rows accumulate independently.
  // Never map a live QModelIndex through that previous source model.
  if(!liveProjection()){state.deferredProjection=true;return;}
  QVector<int> selected;auto restoreToken=[&](quint64 token,qsizetype n){
   if(state.found.testBit(n))return;auto index=tokenIndex(token);if(!index.isValid())return;
   state.found.setBit(n,true);--state.remaining;selected.append(index.row());
  };
  if(std::exchange(state.deferredProjection,false)||terminal){
   // Catch up once when the live source reappears, or at final settlement.
   // Exact selected identities only, not a scan of every model row.
   for(qsizetype n=0;n<state.selected.size();++n)restoreToken(state.selected[n],n);
  }else for(auto token:arrived){auto i=std::lower_bound(state.selected.cbegin(),state.selected.cend(),token);if(i==state.selected.cend()||*i!=token)continue;
   restoreToken(token,i-state.selected.cbegin());}
  if(!selected.isEmpty()){
   std::sort(selected.begin(),selected.end());QItemSelection ranges;
   for(qsizetype i=0;i<selected.size();){int first=selected[i],last=first;while(++i<selected.size()&&selected[i]<=last+1)last=selected[i];ranges.select(proxy->index(first,0),proxy->index(last,proxy->columnCount()-1));}
   table->selectionModel()->select(ranges,QItemSelectionModel::Select|QItemSelectionModel::Rows);
  }
  if(!state.currentDone){auto current=tokenIndex(state.current,qMin(state.currentColumn,proxy->columnCount()-1));
   if(current.isValid()){table->selectionModel()->setCurrentIndex(current,QItemSelectionModel::NoUpdate);state.currentDone=true;}
   else if(terminal){table->selectionModel()->setCurrentIndex(QModelIndex(),QItemSelectionModel::NoUpdate);state.currentDone=true;}
  }
  if(state.currentDone&&projectionExposed){auto anchor=tokenIndex(state.anchor);
   if(anchor.isValid()||terminal||!state.anchor){
    if(anchor.isValid()){
     const auto top=table->indexAt(QPoint(1,1));const auto offset=table->verticalScrollMode()==QAbstractItemView::ScrollPerPixel?state.anchorOffset:0;
     if(tokenAt(top)!=state.anchor||qMax(0,-table->visualRect(anchor).top())!=offset){
      table->scrollTo(anchor,QAbstractItemView::PositionAtTop);if(offset)table->verticalScrollBar()->setValue(table->verticalScrollBar()->value()+offset);
     }
    }else if(!state.scrollDone||terminal)table->verticalScrollBar()->setValue(state.vertical);
    table->horizontalScrollBar()->setValue(state.horizontal);state.scrollDone=true;
   }
  }
  // Keep the anchor through the final sort of an asynchronous refresh,
  // unless real user input has cancelled it. Drop the large token vector
  // once every selected identity has been found; no repeated full scan.
  if(!state.remaining){state.selected.clear();state.found.clear();}
  if(terminal){state.remaining=0;if(!projectionExposed)return;refreshSelection.reset();}
 }
 void syncProjection(){
  const bool next=windowExposed&&isVisible()&&!retired;if(projectionExposed==next)return;projectionExposed=next;
  if(!next){if(activeMenu)activeMenu->close();flushTimer.stop();proxy->setDynamicSortFilter(false);return;}
  // Keep worker demand while hidden; admit queued model rows and sort once
  // when this panel becomes visible, without a per-batch hidden summary.
  flush();if(!proxy->dynamicSortFilter())proxy->setDynamicSortFilter(true);restoreRefresh({},status!="scanning"&&status!="paused");
 }
 UsageSession*session;quint64 id=0,request=0,epoch=0;bool retired=false,windowExposed=true,projectionExposed=false;QString path,status="idle",message;QStackedWidget*pages;QTreeView*table;UsageRows*model;QSortFilterProxyModel*proxy;QToolButton*pause,*stop;QComboBox*mode;QLabel*summary;QTimer flushTimer;QVector<UsageRows::Row> pending;QPointer<QMenu> activeMenu;
 static QToolButton*button(const QString&icon,const QString&tooltip){auto*b=new QToolButton;b->setAutoRaise(true);b->setIcon(compactIcon(icon));b->setToolTip(tooltip);b->setIconSize({18,18});return b;}
 void subscribe(bool force,bool trim=false){if(activeMenu)activeMenu->close();rememberRefresh(force,trim);if(trim)rootReceipt.reset();flushTimer.stop();pending.clear();model->reset(trim);epoch=0;status="scanning";message.clear();updateSummary();session->subscribe(id,++request,path,!partitionOnly(),force);}
 void flush(){flushTimer.stop();if(!pending.isEmpty()){auto arrived=arrivingSelection();proxy->setDynamicSortFilter(false);model->apply(pending);pending.clear();if(projectionExposed&&(model->rowCount()<=12000||status!="scanning"))proxy->setDynamicSortFilter(true);restoreRefresh(arrived);}updateSummary();}
 void updateSummary(){if(!projectionExposed)return;const bool scanning=status=="scanning";pause->setEnabled(scanning||status=="paused"||status=="stopped");pause->setIcon(compactIcon(scanning?"media-playback-pause":"media-playback-start"));pause->setToolTip(scanning?"Pause scan":"Resume scan");stop->setEnabled(scanning||status=="paused");auto title=status=="idle"?QStringLiteral("Choose a location"):status=="scanning"?QStringLiteral("Scanning"):status=="complete"?QStringLiteral("Complete"):status=="partial"?QStringLiteral("Complete · skipped entries !"):status=="paused"?QStringLiteral("Paused"):status=="stopped"?QStringLiteral("Stopped"):QStringLiteral("Error");if(status=="error"&&!message.isEmpty())title+=": "+message.section('\n',0,0).left(100);else if(status!="idle")title+=" · "+(status=="partial"?QStringLiteral("≥ "):QString())+QLocale().formattedDataSize(model->total());summary->setText(title);summary->setToolTip(QStringLiteral("<qt>")+message.toHtmlEscaped().replace('\n',"<br>")+QStringLiteral("</qt>"));}
 void accept(QJsonObject o){if(retired)return;const auto type=o.value("type").toString();if(type=="worker_error"){refreshSelection.reset();rootReceipt.reset();flush();status="error";message=o.value("message").toString();updateSummary();return;}if(quint64(o.value("request").toInteger())!=request)return;const auto e=quint64(o.value("epoch").toInteger());if(type=="begin"){if(activeMenu)activeMenu->close();flushTimer.stop();pending.clear();model->reset();rootReceipt=receipt(o);if(o.value("version").toInt()!=1){refreshSelection.reset();rootReceipt.reset();epoch=0;status="error";message="Unsupported usage worker protocol";updateSummary();return;}epoch=e;const auto resolved=o.value("path").toString();if(refreshSelection){auto&state=*refreshSelection;if(!rootReceipt||state.root!=*rootReceipt||state.path!=resolved||state.request!=request)refreshSelection.reset();else{state.admitted=true;state.found.fill(false);state.remaining=state.selected.size();state.currentDone=!state.current;state.scrollDone=false;state.deferredProjection=false;}}if(resolved.startsWith('/')&&resolved!=path){auto previous=path;path=resolved;if(locationResolved)locationResolved(previous,resolved);}status="scanning";message.clear();updateSummary();return;}if(epoch!=e||(rootReceipt&&decimal(o,"worker_generation")!=std::optional<quint64>(rootReceipt->worker)))return;
  if(type=="rows"){const auto batch=o.value("rows").toArray();if(o.value("version").toInt()!=1||batch.size()>256){refreshSelection.reset();rootReceipt.reset();status="error";message="Invalid usage row batch";updateSummary();return;}const auto previous=pending.size();for(const auto&v:batch){auto r=v.toArray();if((r.size()!=10&&r.size()!=11)||!r[1].isString()||!r[2].isBool()||!r[7].isBool()||!r[8].isBool()||!r[9].isBool()){pending.resize(previous);refreshSelection.reset();rootReceipt.reset();status="error";message="Invalid usage row";updateSummary();return;}const qint64 node=r[0].toInteger(-1),allocated=r[3].toInteger(-1),apparent=r[4].toInteger(-1),items=r[5].toInteger(-1),errors=r[6].toInteger(-1);if(node<=0||allocated<0||apparent<0||items<0||errors<0){pending.resize(previous);refreshSelection.reset();rootReceipt.reset();status="error";message="Invalid usage size or identity";updateSummary();return;}auto name=r[1].toString();const bool safe=r[8].toBool()&&!name.isEmpty()&&!name.contains('/')&&name!="."&&name!="..";pending.append({quint64(node),quint64(allocated),quint64(apparent),quint64(items),quint64(errors),std::move(name),r[2].toBool(),r[7].toBool(),safe,r[9].toBool()});}if(projectionExposed&&!flushTimer.isActive())flushTimer.start();if(pending.size()>=2048)flush();}
  else if(type=="remove"){flush();model->remove(quint64(o.value("node").toInteger()));updateSummary();}else if(type=="state"){status=o.value("status").toString();message=o.value("message").toString();flush();model->setDiagnostics(o.value("diagnostics").toArray());if(projectionExposed&&status!="scanning"&&!proxy->dynamicSortFilter())proxy->setDynamicSortFilter(true);restoreRefresh({},status=="complete"||status=="partial"||status=="error"||status=="stopped");updateSummary();}
 }
 void context(QPoint point){auto i=table->indexAt(point);
  // The blank viewport represents the current analysis, not a selected
  // row. Its menu is useful even when the scan has no entries.
  if(!i.isValid()){
   if(path.isEmpty()||retired)return;ContextAnchorMenu menu(this);menu.setObjectName("usageContextMenu");activeMenu=&menu;
   QPointer<UsagePanel> self(this);const auto scope=path;const auto viewRequest=request,viewEpoch=epoch;
   auto admitted=[self,scope,viewRequest,viewEpoch]{return self&&!self->retired&&self->path==scope&&self->request==viewRequest&&self->epoch==viewEpoch;};
   auto*refresh=menu.addAction(compactIcon("view-refresh"),"Refresh Analysis");connect(refresh,&QAction::triggered,&menu,[self,admitted]{if(admitted())self->subscribe(true);});
   auto*file=menu.addAction(compactIcon("tab-new"),"Open in File Tab");connect(file,&QAction::triggered,&menu,[self,scope,admitted]{if(admitted()&&self->openFileTabRequested)self->openFileTabRequested(scope);});
   menu.execAnchored(table->viewport()->mapToGlobal(point),[&](const QPoint&global){if(!admitted()||!self->projectionExposed)return false;const auto hit=table->viewport()->mapFromGlobal(global);return table->viewport()->rect().contains(hit)&&!table->indexAt(hit).isValid();});if(self)self->activeMenu.clear();return;
  }
  if(!table->selectionModel()->isSelected(i)){table->selectionModel()->select(i,QItemSelectionModel::ClearAndSelect|QItemSelectionModel::Rows);table->setCurrentIndex(i);}const auto*r=model->at(proxy->mapToSource(i).row());if(!r)return;ContextAnchorMenu menu;activeMenu=&menu;const QPersistentModelIndex contextIndex(i),contextCurrent(table->currentIndex());const auto contextSelection=table->selectionModel()->selection();QPointer<UsagePanel> self(this);const auto scope=path;const auto viewRequest=request,viewEpoch=epoch;auto admitted=[self,scope,viewRequest,viewEpoch]{return self&&!self->retired&&self->path==scope&&self->request==viewRequest&&self->epoch==viewEpoch;};const auto target=r->safe?QDir(path).filePath(r->name):QString();if(r->dir&&!target.isEmpty()){auto*a=menu.addAction(compactIcon("folder-open"),"Analyze Folder");connect(a,&QAction::triggered,&menu,[self,target,admitted]{if(admitted()&&self->navigateRequested)self->navigateRequested(target);});auto*file=menu.addAction(compactIcon("tab-new"),"Open in File Tab");connect(file,&QAction::triggered,&menu,[self,target,admitted]{if(admitted()&&self->openFileTabRequested)self->openFileTabRequested(target);});menu.addSeparator();}auto paths=selection();auto*trash=menu.addAction(compactIcon("user-trash"),"Move to Trash");auto*remove=menu.addAction(compactIcon("edit-delete"),"Delete Permanently…");trash->setShortcut(QKeySequence("Delete"));trash->setShortcutContext(Qt::WidgetShortcut);remove->setShortcut(QKeySequence("Shift+Delete"));remove->setShortcutContext(Qt::WidgetShortcut);trash->setEnabled(!paths.isEmpty());remove->setEnabled(!paths.isEmpty());connect(trash,&QAction::triggered,&menu,[self,paths,admitted]{if(admitted()&&self->deleteRequested)self->deleteRequested(paths,false);});connect(remove,&QAction::triggered,&menu,[self,paths,admitted]{if(admitted()&&self->deleteRequested)self->deleteRequested(paths,true);});menu.execAnchored(table->viewport()->mapToGlobal(point),[&](const QPoint&global){if(!admitted()||!self->projectionExposed)return false;const auto hit=table->viewport()->mapFromGlobal(global);return contextIndex.isValid()&&table->viewport()->rect().contains(hit)&&table->indexAt(hit)==contextIndex&&table->currentIndex()==contextCurrent&&table->selectionModel()->selection()==contextSelection;});if(self)self->activeMenu.clear();}
};
