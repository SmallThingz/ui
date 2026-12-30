#include "../portal_drag_transfer.hpp"
#include <QDBusVirtualObject>
#include <QDBusServiceWatcher>
#include <QDir>
#include <QEventLoop>
#include <QTemporaryDir>
#include <cstdio>
#include <cstdlib>

static void need(bool ok,const char*why){if(!ok){fprintf(stderr,"PORTAL_DRAG_TEST_FAIL %s\n",why);std::exit(1);}}
static bool wait(const std::function<bool()>&done,int ms=2500){
    QDeadlineTimer deadline(ms);
    while(!done()&&!deadline.hasExpired()){
        QEventLoop loop;QTimer::singleShot(5,&loop,&QEventLoop::quit);loop.exec();
    }
    return done();
}
// Deliberately synthetic portal implementation. This tests the production
// client contract under a private test bus; it does not qualify a real
// document portal, real file grants, FUSE or a desktop drag transfer.
class SyntheticFileTransfer final: public QDBusVirtualObject {
public:
    int starts=0,adds=0,stops=0,retired=0,files=0;
    QStringList registeredPaths,retrievers;
    bool rejectSecond=false,timeoutSecond=false,denyStart=false,delayStart=false,retireOwner=false;
    QString sender,key,replacePath;
    QDBusConnection bus;
    QDBusServiceWatcher watcher;
    explicit SyntheticFileTransfer(QDBusConnection b):bus(std::move(b)){
        watcher.setConnection(bus);watcher.setWatchMode(QDBusServiceWatcher::WatchForUnregistration);
        connect(&watcher,&QDBusServiceWatcher::serviceUnregistered,this,[this](const QString&s){
            if(s==sender){++retired;sender.clear();key.clear();}
        });
    }
    QString introspect(const QString&)const override{return QString();}
    bool handleMessage(const QDBusMessage&m,const QDBusConnection&c)override{
        if(m.interface()!=MyfmPortalDrag::iface)return false;
        const auto args=m.arguments();
        if(m.member()=="StartTransfer"){
            const auto options=qdbus_cast<QVariantMap>(args.value(0));
            need(args.size()==1&&options.contains("writable")&&!options.value("writable").toBool()&&
                 options.contains("autostop")&&!options.value("autostop").toBool(),"read-only persistent transfer options");
            need(sender.isEmpty(),"single exact sender");sender=m.service();watcher.setWatchedServices({sender});
            ++starts;key=QString("synthetic-%1").arg(starts);registeredPaths.clear();retrievers.clear();
            if(denyStart){c.send(m.createErrorReply(QDBusError::InvalidArgs,"Invalid transfer"));return true;}
            auto reply=m.createReply(QVariantList{key});
            if(delayStart)QTimer::singleShot(200,this,[c,reply]{c.send(reply);});
            else c.send(reply);
            return true;
        }
        if(m.member()=="RetrieveFiles"){
            need(args.size()==2&&args.value(0).toString()==key&&!key.isEmpty()&&
                 m.service().startsWith(':')&&m.service()!=sender,"read by independent recipient and exact live token");
            retrievers.append(m.service());
            c.send(m.createReply(QVariantList{registeredPaths}));
            return true;
        }
        need(args.value(0).toString()==key&&m.service()==sender,"exact source and token");
        if(m.member()=="AddFiles"){
            ++adds;const auto fds=qdbus_cast<QList<QDBusUnixFileDescriptor>>(args.value(1));
            need(args.size()==3&&!fds.isEmpty()&&fds.size()<=16,"bounded actual fd registration");
            for(const auto&fd:fds){struct stat st{};const int flags=::fcntl(fd.fileDescriptor(),F_GETFL);need(fd.isValid()&&
                flags>=0&&(flags&O_PATH)==O_PATH&&!(flags&O_NOFOLLOW)&&::fstat(fd.fileDescriptor(),&st)==0&&
                (S_ISREG(st.st_mode)||S_ISDIR(st.st_mode)),"actual portal-compatible regular or directory fd");}
            if(rejectSecond&&adds==2){
                c.send(m.createErrorReply(QDBusError::AccessDenied,
                    "synthetic-secret /private/owned <b>malicious</b> "+key));return true;
            }
            // Do not send a reply: exercise the actual client D-Bus timeout,
            // not a synthetic returned NoReply pretending to be one.
            if(timeoutSecond&&adds==2)return true;
            files+=int(fds.size());
            for(const auto&fd:fds){
                const auto proc=QByteArray("/proc/self/fd/")+QByteArray::number(fd.fileDescriptor());
                QByteArray path(4096,'\0');const auto n=::readlink(proc.constData(),path.data(),path.size());
                need(n>0&&n<path.size(),"exact synthetic registered descriptor path");
                path.resize(n);
                registeredPaths.append(QFile::decodeName(path));
            }
            if(adds==2&&!replacePath.isEmpty()){
                need(QFile::rename(replacePath,replacePath+".retired"),"replace registered path");
                QFile f(replacePath);need(f.open(QIODevice::WriteOnly|QIODevice::NewOnly)&&f.write("replacement")==11,"synthetic replacement");
            }
            c.send(m.createReply());
            if(adds==2&&retireOwner)need(bus.unregisterService(MyfmPortalDrag::service),"synthetic owner lost");
            return true;
        }
        if(m.member()=="StopTransfer"){++stops;c.send(m.createReply());return true;}
        return false;
    }
};
int main(int argc,char**argv){
    QApplication app(argc,argv);
    need(qEnvironmentVariable("MYFM_PORTAL_SYNTHETIC_TEST")=="1","explicit private test");
    const auto testRoot=qEnvironmentVariable("MYFM_PORTAL_TEST_ROOT");
    need(!testRoot.isEmpty()&&QDir(testRoot).canonicalPath()==testRoot&&testRoot.startsWith("/tmp/")&&
        qEnvironmentVariable("DBUS_SESSION_BUS_ADDRESS").startsWith("unix:path=/tmp/"),"isolated synthetic root and bus");
    QTemporaryDir tmp(testRoot+"/portal.XXXXXX");need(tmp.isValid(),"synthetic dir");
    auto bus=QDBusConnection::sessionBus();need(bus.isConnected(),"private test bus");
    qDBusRegisterMetaType<QList<QDBusUnixFileDescriptor>>();
    SyntheticFileTransfer service(bus);
    need(bus.registerService(MyfmPortalDrag::service)&&bus.registerVirtualObject(MyfmPortalDrag::object,&service),"own synthetic service");
    QList<QUrl> urls;
    for(int i=0;i<17;++i){
        QFile f(tmp.filePath(QString("item-%1").arg(i)));
        need(f.open(QIODevice::WriteOnly|QIODevice::NewOnly)&&f.write("fixture")==7,"private source");
        urls.append(QUrl::fromLocalFile(f.fileName()));
    }
    QObject route;bool admit=true;int calls=0;MyfmPortalDrag::Lease lease;bool allowed=false;QString error;
    auto start=[&](const QList<QUrl>&selection){
        MyfmPortalDrag::Preparation::start(&route,selection,[&]{return admit;},
            [&](MyfmPortalDrag::Lease got,QString detail,bool ok){++calls;lease=std::move(got);error=std::move(detail);allowed=ok;});
    };
    start(urls);
    need(wait([&]{return calls==1;})&&allowed&&lease&&service.starts==1&&service.adds==2&&service.files==17,"complete two-batch admission");
    auto*mime=new QMimeData;mime->setUrls(urls);MyfmPortalDrag::attach(mime,std::move(lease));
    need(mime->urls()==urls&&mime->data(MyfmPortalDrag::mime)=="synthetic-1","standard URI plus exact token");
    const auto privateAddress=qEnvironmentVariable("DBUS_SESSION_BUS_ADDRESS");
    auto a=QDBusConnection::connectToBus(privateAddress,"synthetic-recipient-a");
    auto b=QDBusConnection::connectToBus(privateAddress,"synthetic-recipient-b");
    need(a.isConnected()&&b.isConnected()&&a.baseService()!=b.baseService()&&
         a.baseService()!=service.sender&&b.baseService()!=service.sender,"distinct synthetic target connections");
    auto retrieve=[&](const QDBusConnection&target){
        auto msg=QDBusMessage::createMethodCall(MyfmPortalDrag::service,MyfmPortalDrag::object,MyfmPortalDrag::iface,"RetrieveFiles");
        msg.setAutoStartService(false);msg.setArguments({QString::fromUtf8(mime->data(MyfmPortalDrag::mime)),QVariantMap{}});
        QDBusPendingReply<QStringList> reply=target.asyncCall(msg,250);
        need(wait([&]{return reply.isFinished();})&&!reply.isError(),"actual synthetic token retrieval");
        QStringList expected;for(const auto&url:urls)expected.append(url.toLocalFile());
        need(reply.value()==expected,"all registered paths returned to distinct target");
        for(const auto&path:reply.value()){
            QFile f(path);need(f.open(QIODevice::ReadOnly)&&f.readAll()=="fixture","each target only reads exact source bytes");
        }
        need(service.retired==0&&service.stops==0&&!service.key.isEmpty(),"MIME-owned key remains active during target reads");
    };
    retrieve(a);retrieve(b);
    need(service.retrievers==QStringList{a.baseService(),b.baseService()}&&
         service.starts==1&&service.adds==2,"two independent recipient reads, one registration");
    QDBusConnection::disconnectFromBus("synthetic-recipient-a");
    QDBusConnection::disconnectFromBus("synthetic-recipient-b");
    delete mime;
    need(wait([&]{return service.retired==1;})&&service.sender.isEmpty()&&service.key.isEmpty(),"MIME destruction retires exact sender");
    const auto link=tmp.filePath("symlink");need(::symlink(QFile::encodeName(urls.first().toLocalFile()).constData(),QFile::encodeName(link).constData())==0,"synthetic symlink");
    start({urls.first(),QUrl::fromLocalFile(link)});
    need(wait([&]{return calls==2;})&&!lease&&!allowed&&service.starts==1,"invalid selection no partial portal registration");
    service.rejectSecond=true;service.adds=0;service.files=0;
    start(urls);
    need(wait([&]{return calls==3;})&&!lease&&!allowed&&service.starts==2&&service.adds==2&&service.files==16,"partial refusal never returns lease or retry");
    need(error=="File sharing could not register the complete selection (AddFiles, 16/17 acknowledged): Access denied [org.freedesktop.DBus.Error.AccessDenied]",
         "exact access denial callback stage/count/name; secret path/key/markup omitted");
    need(wait([&]{return service.retired==2;}),"partial failure exact sender retired");
    service.rejectSecond=false;service.adds=0;service.files=0;service.replacePath=urls.first().toLocalFile();
    start(urls);
    need(wait([&]{return calls==4;})&&!lease&&!allowed&&service.starts==3&&service.adds==2,"registered path replacement refuses admission");
    need(wait([&]{return service.retired==3;}),"replacement sender retired");
    service.replacePath.clear();service.retireOwner=true;service.adds=0;service.files=0;
    start(urls);
    need(wait([&]{return calls==5;})&&!lease&&!allowed&&service.starts==4&&service.adds==2,"service owner disappearance refuses admission");
    need(wait([&]{return service.retired==4;}),"lost owner sender retired");
    need(bus.registerService(MyfmPortalDrag::service),"next independent synthetic owner");
    service.retireOwner=false;service.delayStart=true;service.adds=0;service.files=0;
    start(urls);
    need(wait([&]{return service.starts==5;}),"deferred genuine synthetic start admitted");
    admit=false;MyfmPortalDrag::Preparation::cancel(&route);
    need(wait([&]{return service.retired==5;})&&calls==5&&service.adds==0,"late token release: no add, no callback or reissue");
    admit=true;
    service.delayStart=false;service.timeoutSecond=true;service.adds=0;service.files=0;
    start(urls);
    need(wait([&]{return calls==6;})&&!lease&&!allowed&&service.starts==6&&service.adds==2&&service.files==16,
         "actual second-batch timeout refuses complete selection without repeat");
    need(error=="File sharing could not register the complete selection (AddFiles, 16/17 acknowledged): No response before the request deadline [org.freedesktop.DBus.Error.NoReply]",
         "actual timeout exact callback stage/count/name");
    need(wait([&]{return service.retired==6;})&&service.sender.isEmpty(),"timeout exact sender retired");
    service.timeoutSecond=false;service.denyStart=true;service.adds=0;service.files=0;
    start(urls);
    need(wait([&]{return calls==7;})&&!lease&&!allowed&&service.starts==7&&service.adds==0&&service.files==0,
         "StartTransfer refusal no descriptor registration or replay");
    need(error=="File sharing could not start a transfer (StartTransfer, 0/17 acknowledged): Invalid transfer [org.freedesktop.DBus.Error.InvalidArgs]",
         "exact safe literal service reason and actual start error name");
    need(wait([&]{return service.retired==7;})&&service.sender.isEmpty(),"failed start exact sender retired");
    service.denyStart=false;
    // An arbitrary remote error name or message must not leak a key.
    const QDBusError unknown(QDBusMessage::createError("org.freedesktop.portal.Error.synthetic_secret",
                                                      "/private/owned synthetic-secret"));
    need(MyfmPortalDrag::portalErrorName(unknown)=="unrecognized D-Bus error"&&
         MyfmPortalDrag::portalErrorReason(unknown)=="Service returned an error","unknown diagnostic content omitted");
    const auto savedAddress=qgetenv("DBUS_SESSION_BUS_ADDRESS");
    int unknownCalls=7;
    for(const auto&unknown:QList<QByteArray>{QByteArray{},QByteArray("tcp:host=invalid"),savedAddress+';'+savedAddress,
          QByteArray("unix:path=")+QFile::encodeName(tmp.filePath("no-session-bus"))}){
        qputenv("DBUS_SESSION_BUS_ADDRESS",unknown);
        start({urls.first()});
        ++unknownCalls;
        need(wait([&]{return calls==unknownCalls;})&&!lease&&!allowed&&service.starts==7,"unverified bus never permits raw URI fallback");
    }
    qputenv("DBUS_SESSION_BUS_ADDRESS",savedAddress);
    need(bus.unregisterService(MyfmPortalDrag::service),"retire synthetic service");
    start({urls.first()});
    need(wait([&]{return calls==unknownCalls+1;})&&!lease&&allowed&&service.starts==7,"explicit NoOwner permits ordinary URI only, never a fake key");
    // A fresh original press must not be rejected merely because an
    // earlier canceled StartTransfer is still returning. This is an actual
    // asynchronous D-Bus client contract, with a deliberately delayed
    // private synthetic portal; not a real desktop portal or pointer proof.
    need(bus.registerService(MyfmPortalDrag::service),"independent overlap service restored");
    service.delayStart=true;service.adds=0;service.files=0;
    bool firstAdmitted=true,secondAdmitted=true,secondAllowed=false;
    int firstCalls=0,secondCalls=0;QString secondError;MyfmPortalDrag::Lease secondLease;
    MyfmPortalDrag::Preparation::start(&route,{urls.first()},[&]{return firstAdmitted;},
        [&](MyfmPortalDrag::Lease,QString,bool){++firstCalls;});
    need(wait([&]{return service.starts==8;}),"first overlap StartTransfer pending");
    firstAdmitted=false;MyfmPortalDrag::Preparation::cancel(&route);
    // No wait on retirement between these two genuine admission receipts:
    // the second remains held while the original delayed Start settles.
    need(service.retired==7&&service.adds==0&&firstCalls==0,"original canceled but still pending");
    service.delayStart=false;
    MyfmPortalDrag::Preparation::start(&route,{urls.last()},[&]{return secondAdmitted;},
        [&](MyfmPortalDrag::Lease got,QString detail,bool ok){
            ++secondCalls;secondLease=std::move(got);secondError=std::move(detail);secondAllowed=ok;
        });
    need(wait([&]{return service.retired>=8;}),"cancelled original sender retired");
    need(wait([&]{return secondCalls==1;}),"new held gesture terminal callback");
    fprintf(stderr,"MYFM_PORTAL_OVERLAP_RECEIPT first_callbacks=%d second_callbacks=%d allowed=%d starts=%d adds=%d retired=%d error=%s\n",
        firstCalls,secondCalls,int(secondAllowed),service.starts,service.adds,service.retired,qPrintable(secondError));
    need(firstCalls==0&&secondCalls==1&&secondAllowed&&secondLease&&secondError.isEmpty()&&
         service.starts==9&&service.adds==1&&service.files==1&&service.retired==8&&
         service.registeredPaths==QStringList{urls.last().toLocalFile()},
         "fresh held gesture waits for canceled original without extra worker, replay or partial registration");
    auto*secondMime=new QMimeData;secondMime->setUrls({urls.last()});
    MyfmPortalDrag::attach(secondMime,std::move(secondLease));
    need(secondMime->data(MyfmPortalDrag::mime)=="synthetic-9"&&
         secondMime->urls()==QList<QUrl>{urls.last()},"second exclusive exact token and selection");
    delete secondMime;secondAdmitted=false;
    need(wait([&]{return service.retired==9;})&&service.sender.isEmpty()&&service.key.isEmpty(),
         "second exact sender and token retired");
    fprintf(stderr,"MYFM_PORTAL_CANCELED_ORIGINAL_NEW_HELD_GESTURE_PASS\n");
    // A still-admitted ordinary operation is not superseded by an unrelated
    // concurrent route. After explicit abandonment, only the newest held
    // request survives; cancelled, stale and destroyed owners get no callback.
    service.delayStart=true;service.adds=0;service.files=0;
    QObject other,latest;bool originalHeld=true,otherHeld=true,latestHeld=true;
    int originalCalls=0,otherCalls=0,staleCalls=0,latestCalls=0,deniedCalls=0;
    bool latestAllowed=true;QString latestError;
    MyfmPortalDrag::Preparation::start(&route,{urls.first()},[&]{return originalHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++originalCalls;});
    need(wait([&]{return service.starts==10;}),"ordinary operation held pending");
    MyfmPortalDrag::Preparation::start(&other,{urls.last()},[&]{return otherHeld;},
        [&](MyfmPortalDrag::Lease got,QString detail,bool ok){
            ++deniedCalls;need(!got&&!ok&&detail=="File sharing preparation is still busy","unrelated held operation retains ordinary busy error");
        });
    need(deniedCalls==1&&service.starts==10,"no queue behind nonabandoned operation");
    originalHeld=false;MyfmPortalDrag::Preparation::cancel(&route);
    MyfmPortalDrag::Preparation::start(&other,{urls[1]},[&]{return otherHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++otherCalls;});
    otherHeld=false;MyfmPortalDrag::Preparation::cancel(&other);
    bool staleHeld=true;
    MyfmPortalDrag::Preparation::start(&route,{urls[2]},[&]{return staleHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++staleCalls;});
    staleHeld=false;
    auto*destroyed=new QObject;
    int destroyedCalls=0;
    MyfmPortalDrag::Preparation::start(destroyed,{urls[3]},[]{return true;},
        [&](MyfmPortalDrag::Lease,QString,bool){++destroyedCalls;});
    delete destroyed;
    service.delayStart=false;service.denyStart=true;
    MyfmPortalDrag::Preparation::start(&latest,{urls[4]},[&]{return latestHeld;},
        [&](MyfmPortalDrag::Lease got,QString detail,bool ok){
            ++latestCalls;latestError=std::move(detail);latestAllowed=ok;need(!got,"actual newest failure no lease");
        });
    need(wait([&]{return latestCalls==1;})&&!latestAllowed&&
         latestError=="File sharing could not start a transfer (StartTransfer, 0/1 acknowledged): Invalid transfer [org.freedesktop.DBus.Error.InvalidArgs]"&&
         originalCalls==0&&otherCalls==0&&staleCalls==0&&destroyedCalls==0&&
         service.starts==11&&service.adds==0&&service.files==0,"newest held exact failure, other queued identities never admitted");
    need(wait([&]{return service.retired==11;})&&service.sender.isEmpty(),"all failed/cancelled senders retired exactly");
    // An explicitly canceled last queued gesture must not be launched at
    // all; an owner destroyed while waiting likewise invalidates admission.
    service.denyStart=false;service.delayStart=true;
    originalHeld=true;otherHeld=true;
    MyfmPortalDrag::Preparation::start(&route,{urls.first()},[&]{return originalHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++originalCalls;});
    need(wait([&]{return service.starts==12;}),"second abandoned pending original");
    originalHeld=false;MyfmPortalDrag::Preparation::cancel(&route);
    MyfmPortalDrag::Preparation::start(&other,{urls.last()},[&]{return otherHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++otherCalls;});
    otherHeld=false;MyfmPortalDrag::Preparation::cancel(&other);
    need(wait([&]{return service.retired==12;})&&service.starts==12&&service.adds==0&&
         originalCalls==0&&otherCalls==0,"explicit last queued cancellation never opens a sender");

    originalHeld=true;
    MyfmPortalDrag::Preparation::start(&route,{urls.first()},[&]{return originalHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++originalCalls;});
    need(wait([&]{return service.starts==13;}),"third abandoned pending original");
    originalHeld=false;MyfmPortalDrag::Preparation::cancel(&route);
    auto*lastDestroyed=new QObject;
    MyfmPortalDrag::Preparation::start(lastDestroyed,{urls[3]},[]{return true;},
        [&](MyfmPortalDrag::Lease,QString,bool){++destroyedCalls;});
    delete lastDestroyed;
    need(wait([&]{return service.retired==13;})&&service.starts==13&&service.adds==0&&
         originalCalls==0&&otherCalls==0&&destroyedCalls==0,"destroyed last queued request never opens a sender");

    originalHeld=true;staleHeld=true;
    MyfmPortalDrag::Preparation::start(&route,{urls.first()},[&]{return originalHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++originalCalls;});
    need(wait([&]{return service.starts==14;}),"fourth abandoned pending original");
    originalHeld=false;MyfmPortalDrag::Preparation::cancel(&route);
    MyfmPortalDrag::Preparation::start(&other,{urls[2]},[&]{return staleHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++staleCalls;});
    staleHeld=false;
    need(wait([&]{return service.retired==14;})&&service.starts==14&&service.adds==0&&
         originalCalls==0&&staleCalls==0,"unheld last queued request never opens a sender");

    // A fresh ordinary request can proceed; a superseded request which
    // remains nominally admitted cannot steal its newer exact selection.
    originalHeld=true;otherHeld=true;latestHeld=true;latestCalls=0;
    MyfmPortalDrag::Preparation::start(&route,{urls.first()},[&]{return originalHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++originalCalls;});
    need(wait([&]{return service.starts==15;}),"fifth abandoned pending original");
    originalHeld=false;MyfmPortalDrag::Preparation::cancel(&route);
    MyfmPortalDrag::Preparation::start(&other,{urls[4]},[&]{return otherHeld;},
        [&](MyfmPortalDrag::Lease,QString,bool){++otherCalls;});
    service.delayStart=false;
    MyfmPortalDrag::Lease finalLease;
    MyfmPortalDrag::Preparation::start(&latest,{urls[5]},[&]{return latestHeld;},
        [&](MyfmPortalDrag::Lease got,QString detail,bool ok){++latestCalls;latestAllowed=ok;latestError=std::move(detail);finalLease=std::move(got);});
    need(wait([&]{return latestCalls==1;})&&latestAllowed&&latestError.isEmpty()&&finalLease&&
         service.starts==16&&service.adds==1&&service.files==1&&service.registeredPaths==QStringList{urls[5].toLocalFile()}&&
         originalCalls==0&&otherCalls==0&&staleCalls==0&&destroyedCalls==0,"latest exact selection supersedes an older nominally admitted request");
    finalLease.reset();
    need(wait([&]{return service.retired==16;})&&service.sender.isEmpty(),"all exact senders retired");
    fprintf(stderr,"MYFM_PORTAL_OVERLAP_SUPERSEDE_CANCEL_FAILURE_PASS\n");
    fprintf(stderr,"MYFM_SYNTHETIC_PORTAL_CLIENT_CONTRACT_PASS\n");
}
