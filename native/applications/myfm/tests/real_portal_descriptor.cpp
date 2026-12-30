#include "portal_drag_transfer.hpp"
#include <QDir>
#include <QEventLoop>
#include <QFileInfo>
#include <cstdio>
#include <cstdlib>

static void need(bool ok,const char*why){if(!ok){fprintf(stderr,"REAL_PORTAL_DESCRIPTOR_FAIL %s\n",why);std::exit(1);}}
static bool wait(const std::function<bool()>&done,int ms=2500){
    QDeadlineTimer d(ms);
    while(!done()&&!d.hasExpired()){
        QEventLoop loop;QTimer::singleShot(5,&loop,&QEventLoop::quit);loop.exec();
    }
    return done();
}
static void write(const QString&p,const QByteArray&data){
    QFile f(p);need(f.open(QIODevice::WriteOnly|QIODevice::NewOnly)&&f.write(data)==data.size(),"owned fixture write");
}
static QByteArray read(const QString&p){QFile f(p);need(f.open(QIODevice::ReadOnly),"recipient read");return f.readAll();}
int main(int argc,char**argv){
    QApplication app(argc,argv);
    need(argc==3&&qEnvironmentVariable("MYFM_DND_HOST_PORTAL")=="1","private runner required");
    const QString root=QString::fromLocal8Bit(argv[1]);
    const bool baseline=QString::fromLocal8Bit(argv[2])=="baseline";
    need(QDir(root).canonicalPath()==root&&root.contains("/.tmp/external-wayland.")&&qEnvironmentVariable("DBUS_SESSION_BUS_ADDRESS")=="unix:path="+root+"/runtime/bus","exact fixture bus");
    auto ns=[](const char*path){QByteArray b(128,'\0');const auto n=::readlink(path,b.data(),b.size());need(n>0&&n<b.size(),"namespace readlink");b.resize(n);return QString::fromLatin1(b);};
    need(ns("/proc/self/ns/pid")!=qEnvironmentVariable("MYFM_TEST_PARENT_PID_NS")&&
         ns("/proc/self/ns/mnt")!=qEnvironmentVariable("MYFM_TEST_PARENT_MNT_NS"),"private namespaces");
    for(auto p:{"/dev/dri","/dev/snd","/dev/bus/usb","/dev/nvidiactl","/dev/fuse"})need(!QFileInfo::exists(p),"no devices");
    const QString src=root+"/owned-source";
    need(QDir().mkdir(src),"source directory");
    QList<QUrl> urls;
    QList<QByteArray> markers;
    for(int i=0;i<16;++i){const auto p=src+QString("/item-%1.txt").arg(i);const auto marker=QByteArray("synthetic-marker-")+QByteArray::number(i);
        write(p,marker);urls.append(QUrl::fromLocalFile(p));markers.append(marker);}
    const QString dir=src+"/folder";need(QDir().mkdir(dir),"fixture folder");
    write(dir+"/child.txt","folder-marker");
    urls.append(QUrl::fromLocalFile(dir));markers.append("folder-marker");
    QObject route;bool admit=true;
    int calls=0;bool allowed=false;MyfmPortalDrag::Lease lease;QString error;
    auto start=[&](const QList<QUrl>&selection){
        allowed=false;error.clear();lease.reset();
        const auto before=calls;MyfmPortalDrag::Preparation::start(&route,selection,[&]{return admit;},
            [&](MyfmPortalDrag::Lease got,QString e,bool ok){++calls;lease=std::move(got);error=std::move(e);allowed=ok;});
        need(wait([&]{return calls==before+1;}),"one exact completion");
    };
    // Cold first preparation on the real private document portal, then repeat.
    auto stop=std::make_shared<std::atomic_bool>(false);
    const auto probe=MyfmPortalDrag::openFiles(urls,stop);
    need(probe.error.isEmpty()&&probe.files.size()==17,"exact complete descriptors");
    for(qsizetype i=0;i<probe.files.size();++i){
        const int fd=probe.files[i].fileDescriptor(),flags=::fcntl(fd,F_GETFL);
        struct stat held{},named{};
        need(flags>=0&&(flags&O_PATH)==O_PATH&&bool(flags&O_NOFOLLOW)==baseline&&
             ::fstat(fd,&held)==0&&::lstat(QFile::encodeName(urls[i].toLocalFile()).constData(),&named)==0&&held.st_dev==named.st_dev&&held.st_ino==named.st_ino,
             "exact identity/flags on real registered descriptor");
    }
    const auto privateAddress=qEnvironmentVariable("DBUS_SESSION_BUS_ADDRESS");
    const auto target=QDBusConnection::connectToBus(privateAddress,"owned-recipient");
    need(target.isConnected(),"separate real target");
    for(int round=0;round<2;++round){
        start(urls);
        if(baseline){
            need(!allowed&&!lease&&error.startsWith("File sharing could not register the complete selection (AddFiles, 0/17 acknowledged): ")&&
                 error.contains(" [org.freedesktop."),"actual baseline registration rejection with observed stage and portal error name");
            fprintf(stderr,"BASELINE_REAL_PORTAL_ERROR %s\n",qPrintable(error));
            printf("BASELINE_REAL_PORTAL_REJECTED round=%d\n",round+1);fflush(stdout);continue;
        }
        need(allowed&&lease&&!lease->key.isEmpty()&&lease->bus.baseService()!=target.baseService(),"complete first/repeat actual admission");
        auto*mime=new QMimeData;mime->setUrls(urls);MyfmPortalDrag::attach(mime,std::move(lease));
        auto msg=QDBusMessage::createMethodCall(MyfmPortalDrag::service,MyfmPortalDrag::object,MyfmPortalDrag::iface,"RetrieveFiles");
        msg.setAutoStartService(false);msg.setArguments({QString::fromUtf8(mime->data(MyfmPortalDrag::mime)),QVariantMap{}});
        QDBusPendingReply<QStringList> reply=target.asyncCall(msg,1000);
        need(wait([&]{return reply.isFinished();}),"real portal target retrieval");
        if(reply.isError()){fprintf(stderr,"RETRIEVE_ERROR %s\n",qPrintable(reply.error().name()));return 1;}
        const auto files=reply.value();need(files.size()==17,"all files returned");
        for(qsizetype i=0;i<files.size();++i){
            need(read(files[i]+(i==16?"/child.txt":""))==markers[i],"exact target bytes");
        }
        delete mime;
        // Allow normal event-loop retirement, not a new registration retry.
        QEventLoop loop;QTimer::singleShot(25,&loop,&QEventLoop::quit);loop.exec();
        printf("FIXED_REAL_PORTAL_FIRST_REPEAT_PASS round=%d files=17 regular=16 directory=1\n",round+1);fflush(stdout);
    }
    QDBusConnection::disconnectFromBus("owned-recipient");
    if(!baseline){
        const auto symlink=src+"/symlink";
        need(::symlink(QFile::encodeName(urls[0].toLocalFile()).constData(),QFile::encodeName(symlink).constData())==0,"create owned symlink");
        start({urls[0],QUrl::fromLocalFile(symlink)});
        need(!allowed&&!lease&&!error.isEmpty(),"whole mixed symlink selection rejected");
        const auto fifo=src+"/fifo";
        need(::mkfifo(QFile::encodeName(fifo).constData(),0600)==0,"own fifo");
        start({urls[0],QUrl::fromLocalFile(fifo)});
        need(!allowed&&!lease&&!error.isEmpty(),"whole mixed fifo rejected");
        start({urls[0],QUrl::fromLocalFile(src+"/missing")});
        need(!allowed&&!lease&&!error.isEmpty(),"whole mixed missing rejected");
        const auto old=urls[0].toLocalFile();need(QFile::rename(old,old+".retired"),"replace exact selected locator");
        write(old,"replacement");
        need(!MyfmPortalDrag::currentFiles(urls,probe.files,stop),"replacement rejected by exact post-registration identity");
        need(read(old+".retired")==markers[0],"pinned original bytes retained");
        printf("FIXED_REAL_PORTAL_NEGATIVES_PASS\n");
    }
    return 0;
}
