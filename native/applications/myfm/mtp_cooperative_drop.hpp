// Included inside Window. The native source still owns the only MTP
// worker and all pinned tickets. The receiver can request only a local
// pinned destination after actual Drop; no generic URI, Move or replay.
 struct CooperativeMtpOutgoing{
  QString token,origin;QByteArray payload;QJsonArray rows;quint64 tab=0,generation=0,task=0;
  QPointer<MtpSession> worker;QPointer<MtpDeferredDrop::Source> transport;
  std::unique_ptr<MtpSession::DirectoryPin> reservedParent;QString reservedDestination;
  QPointer<MtpDragCapability::SourceTask> channel;
  bool nativeDone=false,handshakeClosed=false,admitted=false,transferDone=false,
       transportClosed=false,started=false,released=false;
 };
 std::shared_ptr<CooperativeMtpOutgoing> cooperativeMtpOutgoing;
 struct CooperativeMtpIncoming{
  QString dest;quint64 task=0;int total=0;bool finished=false;
  std::unique_ptr<MtpSession::DirectoryPin> parent;
  QPointer<QObject> transport;QPointer<MtpDragCapability::TargetTask> channel;
 };
 QHash<quint64,std::shared_ptr<CooperativeMtpIncoming>> cooperativeMtpIncoming;

 void releaseCooperativeMtp(const std::shared_ptr<CooperativeMtpOutgoing>& work){
  if(work->released)return;work->released=true;
  work->reservedParent.reset();
  if(ownedMtpDrag==work->payload)ownedMtpDrag.clear();
  releaseMtpRows(work->token,work->rows);
  if(work->worker&&work->worker->token()==work->token)work->worker->retainDrag({});
 }
 void cleanupCooperativeMtp(const std::shared_ptr<CooperativeMtpOutgoing>& work){
  if(shuttingDown||cooperativeMtpOutgoing!=work||!work->nativeDone)return;
  if(work->admitted?!work->transferDone:!work->handshakeClosed)return;
  releaseCooperativeMtp(work);
  // Keep the authenticated peer alive while the bounded terminal receipt
  // drains, but no longer retain any device tickets or worker admission.
  if(work->admitted&&!work->transportClosed)return;
  cooperativeMtpOutgoing.reset();
  if(work->channel)work->channel->deleteLater();
  if(work->transport)work->transport->deleteLater();
 }
 void finishCooperativeMtp(const std::shared_ptr<CooperativeMtpOutgoing>& work,bool success,bool cancelled,int done,QString error){
  if(shuttingDown||cooperativeMtpOutgoing!=work||work->transferDone)return;
  work->transferDone=true;QPointer<Window> owner(this);
  if(work->channel&&!work->channel->finished(success,cancelled,done,std::move(error))){
   // Invalid internal receipt is a transport failure, never fake success.
   if(work->transport)work->transport->deleteLater();
   work->transportClosed=true;
  }
  if(owner)cleanupCooperativeMtp(work);
 }
 void admitCooperativeMtp(const std::shared_ptr<CooperativeMtpOutgoing>& work,
                          MtpDragCapability::Request request,QLocalSocket* socket){
  if(shuttingDown||cooperativeMtpOutgoing!=work||work->admitted||!work->nativeDone)return;
  work->admitted=true;QPointer<Window> owner(this);
  work->channel=new MtpDragCapability::SourceTask(socket,work->rows.size(),[owner,work]{
   if(owner&&!owner->shuttingDown&&owner->cooperativeMtpOutgoing==work&&work->started&&
      owner->mtpBusy&&work->task&&owner->mtpTaskId==work->task)owner->operationTasks.cancel(work->task);
  },[owner,work]{
   if(!owner||owner->shuttingDown)return;work->transportClosed=true;owner->cleanupCooperativeMtp(work);
  },this);
  work->channel->start();
  if(!owner||shuttingDown)return;
  const auto refuse=[&](QString why){showOperationError(why);finishCooperativeMtp(work,false,false,0,std::move(why));};
  if(!work->channel||!work->channel->connected()){refuse("MTP recipient disconnected before copy admission");return;}
  if(!work->worker||mtp!=work->worker.data()||mtp->token()!=work->token||ownedMtpDrag!=work->payload||
     generation!=work->generation||path!=work->origin||activeTabIdentity()!=work->tab||!stableRows()||mtpBusy||batchActive||undoBusy){
   refuse("Device selection or session changed before copy admission");return;
  }
  if(!work->reservedParent||work->reservedDestination!=request.destination||
     work->reservedParent->identity()!=request.identity||!work->reservedParent->matches(request.destination)||
     !MtpDragCapability::destinationPath(request.destination)||
     ::faccessat(AT_FDCWD,QFile::encodeName(request.destination).constData(),W_OK|X_OK,AT_EACCESS)!=0){
   refuse("Drop destination is unavailable or read-only");return;
  }
  auto receipts=std::make_shared<MtpGetReceipts>();
  receipts->started=[owner,work]{
   if(!owner||owner->shuttingDown||owner->cooperativeMtpOutgoing!=work||!work->channel||!work->channel->connected())return false;
   work->task=owner->mtpTaskId;
   // This is the source's real worker admission, not a promise by the
   // receiver merely accepting the native drop action.
   work->started=work->task&&work->channel->accepted()&&work->channel->connected();return work->started;
  };
  receipts->progress=[owner,work](int done){if(owner&&!owner->shuttingDown&&work->channel)work->channel->progress(done);};
  receipts->finished=[owner,work](bool ok,bool cancelled,int done,QString error){
   if(owner&&!owner->shuttingDown)owner->finishCooperativeMtp(work,ok,cancelled,done,std::move(error));
  };
  // The source independently opens and retains the exact receiver parent
  // receipt. It only consumes its own pinned data, always forceCopy.
  downloadMtpPayload(work->payload,request.destination,true,request.identity,std::move(receipts));
 }
 bool reserveCooperativeMtp(const std::shared_ptr<CooperativeMtpOutgoing>&work,const MtpDragCapability::Request&request){
  if(shuttingDown||cooperativeMtpOutgoing!=work||work->nativeDone||work->reservedParent||work->admitted||
     !work->worker||mtp!=work->worker.data()||mtp->token()!=work->token||ownedMtpDrag!=work->payload||
     generation!=work->generation||path!=work->origin||activeTabIdentity()!=work->tab||!stableRows()||mtpBusy||batchActive||undoBusy)return false;
  auto pin=std::make_unique<MtpSession::DirectoryPin>(request.destination);
  if(!pin->matches(request.destination)||pin->identity()!=request.identity||
     ::faccessat(AT_FDCWD,QFile::encodeName(request.destination).constData(),W_OK|X_OK,AT_EACCESS)!=0)return false;
  work->reservedDestination=request.destination;work->reservedParent=std::move(pin);return true;
 }
 void runCooperativeMtpDrag(QPointer<FileGrid> source,QString token,QJsonArray rows,quint64 tab,quint64 id,QString origin){
  if(!source||!mtp||cooperativeMtpOutgoing){releaseMtpRows(token,rows);return;}
  auto work=std::make_shared<CooperativeMtpOutgoing>();
  work->token=std::move(token);work->rows=std::move(rows);work->origin=std::move(origin);
  work->tab=tab;work->generation=id;work->worker=mtp;work->payload=mtpPayload(work->token,work->rows,false);
  cooperativeMtpOutgoing=work;ownedMtpDrag=work->payload;work->worker->retainDrag(work->token);
  QPointer<Window> owner(this);
  work->transport=new MtpDeferredDrop::Source(work->rows.size(),[owner,work](const MtpDragCapability::Request&request){
   return owner&&!owner->shuttingDown&&owner->reserveCooperativeMtp(work,request);
  },[owner,work](MtpDragCapability::Request request,QLocalSocket* socket){
   if(owner&&!owner->shuttingDown)owner->admitCooperativeMtp(work,std::move(request),socket);
  },[owner,work](QString){
   if(!owner||owner->shuttingDown)return;work->handshakeClosed=true;owner->cleanupCooperativeMtp(work);
  },this);
  const auto offer=work->transport->listen();
  // Only the versioned reservation offer is exported, not the native
  // worker's ticket JSON. Older targets cannot silently copy it.
  const auto action=source->exportVirtualItems(MtpDeferredDrop::mime,offer,work->rows.size());
  if(!owner||owner->shuttingDown)return;
  work->nativeDone=true;
  if(offer.isEmpty()||work->handshakeClosed){
   work->handshakeClosed=true;if(work->transport)work->transport->cancel();
  }else if(work->transport)work->transport->nativeFinished(action);
  else work->handshakeClosed=true;
  if(owner)owner->cleanupCooperativeMtp(work);
 }

 void completeCooperativeMtpIncoming(const std::shared_ptr<CooperativeMtpIncoming>& work,bool ok,bool cancelled,int done,QString error){
  if(shuttingDown||work->finished||cooperativeMtpIncoming.value(work->task)!=work)return;
  work->finished=true;
  operationTasks.progress(work->task,done,work->total,QStringLiteral("items"));
  if(cancelled)operationTasks.acknowledgeCancellation(work->task);
  operationTasks.finish(work->task,ok,error);
  invalidate(work->dest);if(usageSession)usageSession->invalidate(work->dest,true);
  if(path==work->dest)markDirectoryDirty();
  if(!error.isEmpty())showOperationError(error);
  cooperativeMtpIncoming.remove(work->task);
  if(work->channel)work->channel->deleteLater();
  if(work->transport)work->transport->deleteLater();
 }
 void attachCooperativeMtpRecipient(const std::shared_ptr<CooperativeMtpIncoming>&work,QLocalSocket*socket){
  QPointer<Window> owner(this);
   work->channel=new MtpDragCapability::TargetTask(socket,work->total,[owner,work](MtpDragCapability::Reply reply){
    if(!owner||owner->shuttingDown||work->finished)return;
    if(reply.kind==MtpDragCapability::ReplyKind::Accepted){
     owner->operationTasks.activity(work->task,{});
     owner->operationTasks.setCancelHandler(work->task,[work]{return work->channel&&work->channel->cancel();},
       QStringLiteral("Cancelling after current selected item"));
    }else if(reply.kind==MtpDragCapability::ReplyKind::Progress)
     owner->operationTasks.progress(work->task,reply.done,reply.total,QStringLiteral("items"));
    else owner->completeCooperativeMtpIncoming(work,reply.success,reply.cancelled,reply.done,std::move(reply.error));
   },[owner,work](QString error,int done){
    if(owner&&!owner->shuttingDown)owner->completeCooperativeMtpIncoming(work,false,false,done,std::move(error));
   },owner);
   work->channel->start();
 }
 template<class Target,class Offer>
 bool receiveCooperativeMtp(const Offer& offer,const QString& dest){
  if(cooperativeMtpIncoming.size()>=8||!MtpDragCapability::destinationPath(dest))return false;
  auto work=std::make_shared<CooperativeMtpIncoming>();work->dest=dest;work->total=offer.items;
  work->parent=std::make_unique<MtpSession::DirectoryPin>(dest);
  if(!work->parent->matches(dest)||::faccessat(AT_FDCWD,QFile::encodeName(dest).constData(),W_OK|X_OK,AT_EACCESS)!=0)return false;
  // Explicit clipboard Paste. This mirror never opens a USB
  // device itself; the old source's exact pinned worker is authoritative.
  work->task=operationTasks.begin(QStringLiteral("Copy from device"),dest,work->total,QStringLiteral("items"),nullptr,false,false);
  if(!work->task)return false;
  cooperativeMtpIncoming.insert(work->task,work);operationTasks.activity(work->task,"Waiting for source");
  QPointer<Window> owner(this);
  auto*transport=new Target(offer,dest,work->parent->identity(),[owner,work](QLocalSocket* socket){
   if(!owner||owner->shuttingDown||work->finished)return;
   if(!work->parent->matches(work->dest)){
    socket->abort();owner->completeCooperativeMtpIncoming(work,false,false,0,"Copy destination directory changed");return;
   }
   owner->attachCooperativeMtpRecipient(work,socket);
  },[owner,work](QString error){
   if(owner&&!owner->shuttingDown)owner->completeCooperativeMtpIncoming(work,false,false,0,std::move(error));
  },this);
  work->transport=transport;transport->start();
  return !work->finished;
 }
 struct DeferredMtpDrop{
  QString origin,dest;quint64 tab=0,generation=0;int total=0;bool sameOwner=false;
  std::unique_ptr<MtpSession::DirectoryPin> parent;
  QPointer<MtpDeferredDrop::Target> transport;QPointer<QMessageBox> dialog;
 };
 std::shared_ptr<DeferredMtpDrop> deferredMtpDrop;
 bool currentDeferredMtpDrop(const std::shared_ptr<DeferredMtpDrop>&work)const{
  return !shuttingDown&&deferredMtpDrop==work&&dropChoicePending&&isVisible()&&stableRows()&&
    path==work->origin&&activeTabIdentity()==work->tab&&generation==work->generation&&!batchActive&&!mtpBusy&&!undoBusy&&
    work->parent&&work->parent->matches(work->dest)&&
    ::faccessat(AT_FDCWD,QFile::encodeName(work->dest).constData(),W_OK|X_OK,AT_EACCESS)==0;
 }
 void cancelDeferredMtpDrop(const std::shared_ptr<DeferredMtpDrop>&work,QString why={}){
  if(!work||deferredMtpDrop!=work)return;
  deferredMtpDrop.reset();dropChoicePending=false;
  if(work->transport){work->transport->cancel();work->transport->deleteLater();}
  if(work->dialog)work->dialog->reject();
  if(!shuttingDown&&!why.isEmpty())showOperationError(why);
 }
 void revokePendingMtpDrop(){
  revokePendingMtpUpload();
  if(auto incoming=deferredMtpDrop)cancelDeferredMtpDrop(incoming);
  const auto outgoing=cooperativeMtpOutgoing;
  if(outgoing&&!outgoing->admitted&&outgoing->transport)outgoing->transport->cancel();
 }
 void commitDeferredMtpDrop(const std::shared_ptr<DeferredMtpDrop>&work){
  if(!currentDeferredMtpDrop(work)||!work->transport||!work->transport->held()){
   cancelDeferredMtpDrop(work,"Drop selection or destination changed; drag again");return;
  }
  // The same reservation is consumed; no reconnect, no new request.
  // Remove choice ownership before any callback from the transfer.
  deferredMtpDrop.reset();dropChoicePending=false;
  auto*transport=work->transport.data();
  if(work->sameOwner){
   auto*socket=transport->commit();
   if(!socket){transport->deleteLater();showOperationError("Device drop reservation expired");return;}
   // The source Window owns the one user-visible task. A same-owner
   // drop still drains the authenticated receipt, without a duplicate.
   QPointer<Window> owner(this);QPointer<MtpDeferredDrop::Target> guard(transport);
   auto*channel=new MtpDragCapability::TargetTask(socket,work->total,[guard](MtpDragCapability::Reply reply){
    if(guard&&reply.kind==MtpDragCapability::ReplyKind::Finished)guard->deleteLater();
   },[owner,guard](QString error,int){
    if(guard)guard->deleteLater();if(owner&&!owner->shuttingDown)owner->showOperationError(error);
   },transport);
   channel->start();return;
  }
  auto recipient=std::make_shared<CooperativeMtpIncoming>();recipient->dest=work->dest;recipient->total=work->total;
  recipient->parent=std::move(work->parent);recipient->transport=transport;
  recipient->task=operationTasks.begin(QStringLiteral("Copy from device"),recipient->dest,recipient->total,QStringLiteral("items"),nullptr,false,false);
  if(!recipient->task){transport->cancel();transport->deleteLater();return;}
  cooperativeMtpIncoming.insert(recipient->task,recipient);operationTasks.activity(recipient->task,"Waiting for source");
  auto*socket=transport->commit();
  if(!socket){completeCooperativeMtpIncoming(recipient,false,false,0,"Device drop reservation expired");return;}
  attachCooperativeMtpRecipient(recipient,socket);
 }
 bool receiveCooperativeMtpDrop(const QByteArray&data,const QString&dest){
  const auto offer=MtpDeferredDrop::Offer::decode(data);
  if(!offer||dropChoicePending||deferredMtpDrop||cooperativeMtpIncoming.size()>=8||!MtpDragCapability::destinationPath(dest))return false;
  auto work=std::make_shared<DeferredMtpDrop>();work->origin=path;work->dest=dest;work->tab=activeTabIdentity();
  work->generation=generation;work->total=offer->items;
  work->sameOwner=offer->source==::getpid()&&cooperativeMtpOutgoing&&cooperativeMtpOutgoing->transport&&
    cooperativeMtpOutgoing->transport->offerMatches(data);
  work->parent=std::make_unique<MtpSession::DirectoryPin>(dest);
  deferredMtpDrop=work;dropChoicePending=true;
  if(!currentDeferredMtpDrop(work)){cancelDeferredMtpDrop(work);return false;}
  QPointer<Window> owner(this);std::weak_ptr<DeferredMtpDrop> weak=work;
  auto*target=new MtpDeferredDrop::Target(*offer,dest,work->parent->identity(),[owner,weak](QString error){
   if(owner)if(auto work=weak.lock())owner->cancelDeferredMtpDrop(work,std::move(error));
  },this);
  work->transport=target;
  // Bounded local authenticated ACK before the real native Drop returns.
  // No task or file I/O before the user's subsequent explicit choice.
  if(!target->reserve()||!owner||!currentDeferredMtpDrop(work)){
   if(owner)owner->cancelDeferredMtpDrop(work);return false;
  }
  QTimer::singleShot(0,this,[this,work]{
   if(!currentDeferredMtpDrop(work)||!work->transport||!work->transport->held()){
    cancelDeferredMtpDrop(work,"Drop selection or destination changed; drag again");return;
   }
   auto*dialog=new QMessageBox(QMessageBox::Question,tr("Drop files"),tr("Copy %1 item(s) from device?").arg(work->total),QMessageBox::NoButton,this);
   work->dialog=dialog;dialog->setOption(QMessageBox::Option::DontUseNativeDialog,true);
   dialog->setObjectName("virtualDropChoice");dialog->setAttribute(Qt::WA_DeleteOnClose);
   dialog->setTextFormat(Qt::PlainText);dialog->setInformativeText(work->dest);
   auto*copy=dialog->addButton(tr("Copy"),QMessageBox::AcceptRole);copy->setObjectName("virtualDropCopy");
   auto*cancel=dialog->addButton(QMessageBox::Cancel);cancel->setObjectName("virtualDropCancel");
   copy->setAutoDefault(false);cancel->setAutoDefault(false);dialog->setDefaultButton(cancel);dialog->setEscapeButton(cancel);
   connect(dialog,&QMessageBox::finished,this,[this,dialog,copy,work](int){
    if(deferredMtpDrop!=work)return;work->dialog.clear();
    if(dialog->clickedButton()==copy)commitDeferredMtpDrop(work);else cancelDeferredMtpDrop(work);
   });
   dialog->open();QWidget::setTabOrder(cancel,copy);QWidget::setTabOrder(copy,cancel);cancel->setFocus(Qt::OtherFocusReason);
  });
  return true;
 }
 bool receiveCooperativeMtpClipboard(const QByteArray& data,const QString&dest){
  const auto offer=MtpClipboardCapability::Offer::decode(data);
  return offer&&receiveCooperativeMtp<MtpClipboardCapability::Target>(*offer,dest);
 }
 void retireCooperativeMtp(){
  // Logical Window retirement precedes destruction of its C++ members.
  // Tear down channels while all captured callback owners are still valid.
  revokePendingMtpUpload();
  if(auto pending=deferredMtpDrop)cancelDeferredMtpDrop(pending);
  auto outgoing=std::exchange(cooperativeMtpOutgoing,{});
  if(outgoing){if(outgoing->channel)delete outgoing->channel.data();if(outgoing->transport)delete outgoing->transport.data();}
  auto incoming=std::exchange(cooperativeMtpIncoming,{});
  for(auto&work:incoming){if(work->channel)delete work->channel.data();if(work->transport)delete work->transport.data();}
 }
