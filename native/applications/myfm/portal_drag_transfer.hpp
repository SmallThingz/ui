#pragma once

#include <QApplication>
#include <QDeadlineTimer>
#include <QDBusConnection>
#include <QDBusError>
#include <QDBusMessage>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDBusUnixFileDescriptor>
#include <QDBusMetaType>
#include <QFile>
#include <QFutureWatcher>
#include <QMimeData>
#include <QPointer>
#include <QTimer>
#include <QUuid>
#include <QtConcurrent>
#include <atomic>
#include <functional>
#include <memory>
#include <optional>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>

namespace MyfmPortalDrag {
inline constexpr auto mime="application/vnd.portal.filetransfer";
inline constexpr auto service="org.freedesktop.portal.Documents";
inline constexpr auto object="/org/freedesktop/portal/documents";
inline constexpr auto iface="org.freedesktop.portal.FileTransfer";
inline constexpr qsizetype maxFiles=256;
inline constexpr qsizetype batchSize=16;
inline constexpr int budgetMs=900;
inline constexpr int callMs=250;

// A D-Bus error name is protocol metadata. Never expose arbitrary
// service messages: they may include a private path or transfer key.
// Keep only a bounded protocol name and exact known path-free reasons.
inline QString portalErrorName(const QDBusError&error){
    const auto name=error.name();
    // Qt's standard D-Bus names and the document portal's exact
    // public error namespace. Unknown names can contain arbitrary data.
    if(error.type()!=QDBusError::Other&&error.type()!=QDBusError::NoError&&
       name==QDBusError::errorString(error.type()))return name;
    for(const auto safe:{"org.freedesktop.DBus.Error.NameHasNoOwner",
                         "org.freedesktop.portal.Error.Cancelled","org.freedesktop.portal.Error.Exists",
                         "org.freedesktop.portal.Error.Failed","org.freedesktop.portal.Error.InvalidArgument",
                         "org.freedesktop.portal.Error.NotAllowed","org.freedesktop.portal.Error.NotFound",
                         "org.freedesktop.portal.Error.WindowDestroyed"})
        if(name==QLatin1StringView(safe))return name;
    return QStringLiteral("unrecognized D-Bus error");
}
inline QString portalErrorReason(const QDBusError&error){
    // These exact service diagnostics are static, path-free strings.
    const auto message=error.message();
    for(const auto safe:{"Invalid fd passed","Invalid file descriptor","Invalid transfer",
                         "Not allowed in sandbox","Invalid flags","Invalid filename passed","Invalid parent directory"})
        if(message==QLatin1StringView(safe))return QString::fromLatin1(safe);
    const auto name=portalErrorName(error);
    if(name=="org.freedesktop.portal.Error.NotAllowed")return QStringLiteral("Access denied");
    if(name=="org.freedesktop.portal.Error.InvalidArgument")return QStringLiteral("Request arguments rejected");
    if(name=="org.freedesktop.portal.Error.Cancelled")return QStringLiteral("Service cancelled the request");
    if(name=="org.freedesktop.portal.Error.NotFound")return QStringLiteral("Requested object not found");
    if(name=="org.freedesktop.portal.Error.Exists")return QStringLiteral("Requested object already exists");
    if(name=="org.freedesktop.portal.Error.WindowDestroyed")return QStringLiteral("Original window was destroyed");
    if(name=="org.freedesktop.DBus.Error.NameHasNoOwner")return QStringLiteral("Service no longer has an owner");
    switch(error.type()){
        case QDBusError::AccessDenied:return QStringLiteral("Access denied");
        case QDBusError::NoReply:
        case QDBusError::Timeout:
        case QDBusError::TimedOut:return QStringLiteral("No response before the request deadline");
        case QDBusError::InvalidArgs:
        case QDBusError::InvalidSignature:return QStringLiteral("Request arguments rejected");
        case QDBusError::LimitsExceeded:return QStringLiteral("Service limit exceeded");
        case QDBusError::ServiceUnknown:
        case QDBusError::NoServer:return QStringLiteral("Service unavailable");
        case QDBusError::Disconnected:return QStringLiteral("Connection closed");
        case QDBusError::UnknownMethod:
        case QDBusError::UnknownInterface:
        case QDBusError::NotSupported:return QStringLiteral("Operation unsupported by service");
        default:return QStringLiteral("Service returned an error");
    }
}
inline QString portalFailure(const QString&summary,const QString&stage,
                             qsizetype acknowledged,qsizetype total,const QDBusError&error){
    return QStringLiteral("%1 (%2, %3/%4 acknowledged): %5 [%6]")
        .arg(summary,stage).arg(acknowledged).arg(total).arg(portalErrorReason(error),portalErrorName(error));
}

// One named connection per admitted preparation. It is never reused by a
// replacement gesture or a different portal owner. Portal 1.22 removes a
// dead sender's transfers even if StartTransfer returned too late for us.
struct Transfer {
    QString name,owner,key;
    QDBusConnection bus;
    QList<QDBusUnixFileDescriptor> files;
    explicit Transfer(QString n,QDBusConnection b):name(std::move(n)),bus(std::move(b)){}
    ~Transfer(){
        if(!owner.isEmpty()&&!key.isEmpty()){
            auto m=QDBusMessage::createMethodCall(owner,object,iface,"StopTransfer");
            m.setAutoStartService(false);m.setArguments({key});
            bus.send(m); // best effort; disconnect retires even an unknown key
        }
        QDBusConnection::disconnectFromBus(name);
    }
};
using Lease=std::shared_ptr<Transfer>;
inline void attach(QMimeData *data,Lease lease){
    if(!lease||lease->key.isEmpty())return;
    data->setData(mime,lease->key.toUtf8());
    // Keep the genuine key until the native QDrag's exact MIME owner dies.
    // No source deletion or writable document permission is requested.
    QObject::connect(data,&QObject::destroyed,qApp,[lease=std::move(lease)]()mutable{lease.reset();});
}

struct Descriptors {
    QList<QDBusUnixFileDescriptor> files;
    QString error;
};
// Potentially slow filesystem opens run outside GUI. A selection is
// either fully prepared with exact descriptors or refused; no partial
// registration or hidden retry of a rejected portal transfer.
inline Descriptors openFiles(const QList<QUrl>&urls,const std::shared_ptr<std::atomic_bool>&cancelled){
    Descriptors result;
    if(urls.isEmpty()||urls.size()>maxFiles){result.error="File sharing selection is too large";return result;}
    QList<QDBusUnixFileDescriptor> fds;fds.reserve(urls.size());
    for(const auto&url:urls){
        if(cancelled->load())return result;
        const auto path=url.toLocalFile();const auto native=QFile::encodeName(path);
        if(!url.isLocalFile()||!url.authority().isEmpty()||url.hasQuery()||url.hasFragment()||
           !path.startsWith('/')||path.startsWith("//")||path.contains(QChar(0))||
           QFile::decodeName(native)!=path||QByteArray::fromPercentEncoding(url.path(QUrl::FullyEncoded).toLatin1())!=native){
            result.error="File sharing selection is not entirely local";return result;
        }
        const int fd=::open(native.constData(),O_PATH|O_NOFOLLOW|O_CLOEXEC);
        if(fd<0){result.error="File sharing could not open the selected item";return result;}
        QDBusUnixFileDescriptor pinned;pinned.giveFileDescriptor(fd);
        struct stat st{},named{};
        if(!pinned.isValid()||::fstat(fd,&st)!=0||::lstat(native.constData(),&named)!=0||
           st.st_dev!=named.st_dev||st.st_ino!=named.st_ino||
           (!S_ISREG(st.st_mode)&&!S_ISDIR(st.st_mode))){
            result.error="File sharing selection changed or is unsupported";return result;
        }
        // The document portal rejects O_PATH descriptors bearing O_NOFOLLOW.
        // Reopen the held kernel object, never the selected pathname again.
        const auto proc=QByteArray("/proc/self/fd/")+QByteArray::number(pinned.fileDescriptor());
        const int portalFd=::open(proc.constData(),O_PATH|O_CLOEXEC);
        if(portalFd<0){result.error="File sharing could not prepare the selected item";return result;}
        QDBusUnixFileDescriptor descriptor;descriptor.giveFileDescriptor(portalFd);
        struct stat reopened{};
        const int flags=::fcntl(portalFd,F_GETFL);
        const int descriptorFlags=::fcntl(portalFd,F_GETFD);
        if(!descriptor.isValid()||flags<0||(flags&O_PATH)!=O_PATH||(flags&O_NOFOLLOW)||
           descriptorFlags<0||!(descriptorFlags&FD_CLOEXEC)||
           ::fstat(portalFd,&reopened)!=0||st.st_dev!=reopened.st_dev||st.st_ino!=reopened.st_ino||
           (st.st_mode&S_IFMT)!=(reopened.st_mode&S_IFMT)){
            result.error="File sharing selection changed or is unsupported";return result;
        }
        fds.append(descriptor);
    }
    if(cancelled->load())return result;
    result.files=std::move(fds);return result;
}
inline Lease openConnection(const QString&name,const QByteArray&address,const std::shared_ptr<std::atomic_bool>&cancelled){
    if(cancelled->load()||address.contains(';')||address.contains('\0')||
       (!address.startsWith("unix:path=")&&!address.startsWith("unix:abstract=")))return {};
    // Existing explicitly supplied local session bus only. No autolaunch,
    // new service activation, alternate transport or other session.
    auto bus=QDBusConnection::connectToBus(QString::fromUtf8(address),name);
    auto transfer=std::make_shared<Transfer>(name,std::move(bus));
    if(!transfer->bus.isConnected()||cancelled->load())return {};
    return transfer;
}

// The portal stores paths, not an atomic immutable file snapshot. Check
// every current locator against the held accepted descriptor after the
// last AddFiles call, outside GUI. A later external rename remains ordinary
// local URI semantics; we never claim immutable data or delete the source.
inline bool currentFiles(const QList<QUrl>&urls,const QList<QDBusUnixFileDescriptor>&files,
                         const std::shared_ptr<std::atomic_bool>&cancelled){
    if(urls.size()!=files.size()||files.isEmpty())return false;
    for(qsizetype i=0;i<files.size();++i){
        if(cancelled->load())return false;
        const auto native=QFile::encodeName(urls.at(i).toLocalFile());
        struct stat held{},named{};
        if(!files.at(i).isValid()||::fstat(files.at(i).fileDescriptor(),&held)!=0||::lstat(native.constData(),&named)!=0||
           held.st_dev!=named.st_dev||held.st_ino!=named.st_ino||
           (held.st_mode&S_IFMT)!=(named.st_mode&S_IFMT))return false;
    }
    return !cancelled->load();
}
class Preparation final:public QObject {
    using Admitted=std::function<bool()>;
    using Ready=std::function<void(Lease,QString,bool)>;
    struct Queued {
        QPointer<QObject> route;
        QList<QUrl> urls;
        Admitted admitted;
        Ready ready;
    };
    static inline QPointer<Preparation> active;
    static inline std::optional<Queued> queued;
    QPointer<QObject> route;
    Admitted admitted;
    Ready ready;
    QTimer deadline;
    QDeadlineTimer budget{budgetMs,Qt::PreciseTimer};
    std::shared_ptr<std::atomic_bool> cancelled=std::make_shared<std::atomic_bool>(false);
    QList<QUrl> urls;
    QFutureWatcher<Lease>*connecting=nullptr;
    QFutureWatcher<Descriptors>*opening=nullptr;
    QFutureWatcher<bool>*verifying=nullptr;
    QDBusPendingCallWatcher*pending=nullptr;
    Lease transfer;
    qsizetype added=0;
    bool completed=false,delivering=false,abandoned=false;
    bool current()const{return !completed&&route&&admitted&&admitted()&&!budget.hasExpired();}
    void retire(){
        if(completed&&!connecting&&!opening&&!verifying&&!pending&&!delivering){
            transfer.reset();
            if(active==this){
                active.clear();
                // The current watcher callback and its deferred deletion may
                // still own the old connection. Admit the next held gesture
                // only after this retirement turn has unwound.
                if(queued)QMetaObject::invokeMethod(qApp,[]{
                    if(active||!queued)return;
                    auto next=std::move(*queued);queued.reset();
                    if(next.route)start(next.route.data(),next.urls,std::move(next.admitted),std::move(next.ready));
                },Qt::QueuedConnection);
            }
            deleteLater();
        }
    }
    void finish(Lease lease,QString error,bool notify=true,bool directUri=false){
        if(completed)return;
        const bool deliver=notify&&route&&admitted&&admitted();
        completed=true;cancelled->store(true);deadline.stop();
        auto cb=std::move(ready);admitted={};
        // Outstanding Start/Add is never forgotten. If a reply arrives after
        // retirement it cannot admit another drag, and the dedicated sender
        // will be disconnected even if the returned key is unknown.
        if(!pending)transfer.reset();
        delivering=true;
        if(deliver&&cb){const bool allowed=bool(lease)||directUri;cb(std::move(lease),std::move(error),allowed);}
        delivering=false;retire();
    }
    void abandon(){
        // A successfully delivered lease may still be in the native drag's
        // nested event loop. Cancellation cannot mark that lease abandoned.
        if(completed)return;
        abandoned=true;
        finish({}, {},false);
    }
    template<typename Fn>void call(QDBusMessage message,Fn callback){
        if(!current()){finish({},"File sharing preparation expired");return;}
        const qint64 remaining=budget.remainingTime();
        if(remaining<=0){finish({},"File sharing preparation expired");return;}
        message.setAutoStartService(false);
        pending=new QDBusPendingCallWatcher(transfer->bus.asyncCall(message,int(qMin<qint64>(callMs,remaining))),this);
        connect(pending,&QDBusPendingCallWatcher::finished,this,[this,callback=std::move(callback)](QDBusPendingCallWatcher*w){
            if(w!=pending)return;
            pending=nullptr;
            if(!completed)callback(w);
            w->deleteLater();
            retire();
        });
    }
    void recheckOwner(){
        auto m=QDBusMessage::createMethodCall("org.freedesktop.DBus","/org/freedesktop/DBus","org.freedesktop.DBus","GetNameOwner");
        m.setArguments({QString::fromLatin1(service)});
        call(std::move(m),[this](QDBusPendingCallWatcher*w){
            QDBusPendingReply<QString> r=*w;
            if(r.isError()){finish({},portalFailure("File sharing service changed; drag again","GetNameOwner",added,urls.size(),r.error()));return;}
            if(r.value()!=transfer->owner){finish({},QStringLiteral("File sharing service owner changed (GetNameOwner, %1/%2 acknowledged); drag again").arg(added).arg(urls.size()));return;}
            if(!current()){finish({},"File sharing preparation expired");return;}
            transfer->files.clear();
            auto prepared=transfer;finish(std::move(prepared),{});
        });
    }
    void verifyRegistered(){
        if(!current()){finish({},"File sharing preparation expired");return;}
        verifying=new QFutureWatcher<bool>(this);
        connect(verifying,&QFutureWatcherBase::finished,this,[this]{
            auto*w=verifying;verifying=nullptr;const bool same=w->result();w->deleteLater();
            if(completed){retire();return;}
            if(!same||!current()){finish({},"File sharing selection changed; drag again");return;}
            recheckOwner();
        });
        verifying->setFuture(QtConcurrent::run([selection=urls,files=transfer->files,stop=cancelled]{
            return currentFiles(selection,files,stop);
        }));
    }
    void nextBatch(){
        if(!current()){finish({},"File sharing preparation expired");return;}
        if(added==transfer->files.size()){
            verifyRegistered();return;
        }
        const auto count=qMin(batchSize,transfer->files.size()-added);
        const auto batch=transfer->files.mid(added,count);
        auto m=QDBusMessage::createMethodCall(transfer->owner,object,iface,"AddFiles");
        m.setArguments({transfer->key,QVariant::fromValue(batch),QVariantMap{}});
        call(std::move(m),[this,count](QDBusPendingCallWatcher*w){
            QDBusPendingReply<> r=*w;
            if(r.isError()){finish({},portalFailure("File sharing could not register the complete selection","AddFiles",added,urls.size(),r.error()));return;}
            added+=count;nextBatch();
        });
    }
    void startTransfer(){
        auto start=QDBusMessage::createMethodCall(transfer->owner,object,iface,"StartTransfer");
        start.setArguments({QVariantMap{{"writable",false},{"autostop",false}}});
        call(std::move(start),[this](QDBusPendingCallWatcher*answer){
            QDBusPendingReply<QString> key=*answer;
            if(key.isError()){finish({},portalFailure("File sharing could not start a transfer","StartTransfer",added,urls.size(),key.error()));return;}
            if(key.value().isEmpty()||key.value().size()>4096||key.value().contains(QChar(0))){
                finish({},QStringLiteral("File sharing returned an invalid transfer receipt (StartTransfer, %1/%2 acknowledged)").arg(added).arg(urls.size()));return;
            }
            transfer->key=key.value();nextBatch();
        });
    }
    void prepareDescriptors(){
        if(!current()){finish({},"File sharing preparation expired");return;}
        opening=new QFutureWatcher<Descriptors>(this);
        connect(opening,&QFutureWatcherBase::finished,this,[this]{
            auto*w=opening;opening=nullptr;auto result=w->result();w->deleteLater();
            if(completed){retire();return;}
            if(!current()){finish({},"File sharing preparation expired");return;}
            if(result.files.size()!=urls.size()||result.files.isEmpty()){
                finish({},result.error.isEmpty()?QStringLiteral("File sharing selection unavailable"):result.error);return;
            }
            transfer->files=std::move(result.files);startTransfer();
        });
        opening->setFuture(QtConcurrent::run([selection=urls,stop=cancelled]{return openFiles(selection,stop);}));
    }
    void begin(){
        auto m=QDBusMessage::createMethodCall("org.freedesktop.DBus","/org/freedesktop/DBus","org.freedesktop.DBus","GetNameOwner");
        m.setArguments({QString::fromLatin1(service)});
        call(std::move(m),[this](QDBusPendingCallWatcher*w){
            QDBusPendingReply<QString> r=*w;
            if(r.isError()||!r.value().startsWith(':')){
                // Only the bus daemon's explicit negative owner reply is
                // absence. Qt may still independently request/activate
                // portal integration if a raw URI drag is admitted.
                const bool absent=r.isError()&&r.error().name()=="org.freedesktop.DBus.Error.NameHasNoOwner";
                const auto reason=r.isError()&&!absent?portalFailure("File sharing service unavailable","GetNameOwner",added,urls.size(),r.error())
                    :QStringLiteral("File sharing service unavailable");
                finish({},reason,true,absent);return;
            }
            transfer->owner=r.value();prepareDescriptors();
        });
    }

    Preparation(QObject*owner,Admitted a,Ready cb):QObject(qApp),route(owner),admitted(std::move(a)),ready(std::move(cb)){
        deadline.setSingleShot(true);
        connect(&deadline,&QTimer::timeout,this,[this]{finish({},"File sharing preparation expired");});
        connect(owner,&QObject::destroyed,this,[this]{abandon();});
    }
public:
    static void cancel(QObject*owner){
        if(queued&&queued->route==owner)queued.reset();
        if(active&&active->route==owner)active->abandon();
    }
    static void start(QObject*owner,const QList<QUrl>&urls,Admitted admitted,Ready ready){
        if(!owner||!admitted())return;
        if(active){
            // An explicitly abandoned operation still owns its one worker
            // or D-Bus sender until retirement. Remember only the newest
            // genuine held gesture; no second worker, retry or stale callback.
            if(active->abandoned){
                queued=Queued{owner,urls,std::move(admitted),std::move(ready)};
                return;
            }
            ready({},"File sharing preparation is still busy",false);return;
        }
        // A new press before a posted retirement drain supersedes its
        // waiting gesture. The posted drain then observes an empty queue.
        queued.reset();
        qDBusRegisterMetaType<QList<QDBusUnixFileDescriptor>>();
        auto*p=new Preparation(owner,std::move(admitted),std::move(ready));active=p;
        p->urls=urls;
        const auto name=QStringLiteral("myfm-drag-")+QUuid::createUuid().toString(QUuid::WithoutBraces);
        p->connecting=new QFutureWatcher<Lease>(p);
        connect(p->connecting,&QFutureWatcherBase::finished,p,[p]{
            auto*w=p->connecting;p->connecting=nullptr;auto result=w->result();w->deleteLater();
            if(p->completed){p->retire();return;}
            if(!p->current()){p->finish({},"File sharing preparation expired");return;}
            // A missing or unverified bus is NOT proof that the portal is absent.
            if(!result){p->finish({},"File sharing session could not be verified");return;}
            p->transfer=std::move(result);p->begin();
        });
        p->deadline.start(budgetMs);
        p->connecting->setFuture(QtConcurrent::run([name,address=qgetenv("DBUS_SESSION_BUS_ADDRESS"),stop=p->cancelled]{return openConnection(name,address,stop);}));

    }
};
}
