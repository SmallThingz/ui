#pragma once

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QJsonObject>
#include <QList>
#include <QStringList>
#include <QSet>
#include <QUrl>
#include <optional>
#include <memory>
#include <cerrno>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>

// A dropped file URL is a locator, not permission to manipulate an object
// selected later. Keep the exact object receipt while the user decides.
struct LocalDropEntry {
    QString path, identity;
    bool directory=false, symlink=false;
    static std::optional<LocalDropEntry> read(const QString&path) {
        const auto native=QFile::encodeName(path);
        if(!path.startsWith('/')||path.contains(QChar(0))||QFile::decodeName(native)!=path)return {};
        struct stat st{};
        if(::lstat(native.constData(),&st)!=0||
           (!S_ISREG(st.st_mode)&&!S_ISDIR(st.st_mode)&&!S_ISLNK(st.st_mode)))return {};
        const auto identity=QStringLiteral("%1:%2:%3:%4:%5:%6")
            .arg(qulonglong(st.st_dev)).arg(qulonglong(st.st_ino))
            .arg(qlonglong(st.st_ctim.tv_sec)).arg(qlonglong(st.st_ctim.tv_nsec))
            .arg(qulonglong(st.st_size)).arg(qulonglong(st.st_mode));
        return LocalDropEntry{path,identity,S_ISDIR(st.st_mode),S_ISLNK(st.st_mode)};
    }
    bool current()const{const auto now=read(path);return now&&now->identity==identity;}
};
inline std::optional<QString> localDropUrlPath(QUrl url){
    if(!url.isLocalFile()||url.hasQuery()||url.hasFragment())return {};
    // RFC file://localhost is explicitly the local machine; do not resolve
    // hostnames or interpret a remote/credentialed URI as a local path.
    const auto host=url.host(QUrl::FullyEncoded),authority=url.authority(QUrl::FullyEncoded);
    if(!authority.isEmpty()){
        if(host.compare(QStringLiteral("localhost"),Qt::CaseInsensitive)!=0||authority!=host||
           url.port(-1)!=-1)return {};
        url.setHost(QString());
    }
    const auto file=url.toLocalFile();
    if(!file.startsWith('/')||file.startsWith("//")||file.contains(QChar(0)))return {};
    const auto raw=QByteArray::fromPercentEncoding(url.path(QUrl::FullyEncoded).toLatin1());
    if(raw!=QFile::encodeName(file))return {};
    return file;
}
struct LocalDropSelection {
    QString destination,destinationDev,destinationIno,destinationMode;
    QList<LocalDropEntry> entries;
    bool canMove=true,canLink=true;

    static std::optional<LocalDropSelection> capture(const QString&dest,const QStringList&files){
        const auto canonical=QFileInfo(dest).canonicalFilePath();
        const auto dir=LocalDropEntry::read(canonical);
        if(!dir||!dir->directory||dir->symlink||files.isEmpty()||
           ::faccessat(AT_FDCWD,QFile::encodeName(canonical).constData(),W_OK|X_OK,AT_EACCESS)!=0)return {};
        LocalDropSelection result{canonical,dir->identity.section(':',0,0),dir->identity.section(':',1,1),dir->identity.section(':',5,5),{}};
        QSet<QString> names;
        for(const auto&file:files){
            const auto source=LocalDropEntry::read(file);
            const auto parent=QFileInfo(QFileInfo(file).absolutePath()).canonicalFilePath();
            if(!source||parent.isEmpty())return {};
            const auto name=QFileInfo(file).fileName();
            if(name.isEmpty()||name=="."||name=="..")return {};
            if(source->directory&&!source->symlink){
                const auto actual=QFileInfo(file).canonicalFilePath();
                if(actual.isEmpty()||canonical==actual||canonical.startsWith(actual+"/"))return {};
            }
            const auto target=QDir(canonical).filePath(name);
            const auto targetNative=QFile::encodeName(target);
            struct stat st{};
            const bool absent=::lstat(targetNative.constData(),&st)!=0&&errno==ENOENT;
            const bool distinct=!names.contains(name);names.insert(name);
            result.canMove &= distinct&&parent!=canonical&&absent&&
                ::faccessat(AT_FDCWD,QFile::encodeName(parent).constData(),W_OK|X_OK,AT_EACCESS)==0;
            result.canLink &= distinct&&absent;
            result.entries.append(*source);
        }
        return result;
    }
    QStringList paths()const{QStringList result;for(const auto&e:entries)result<<e.path;return result;}
    bool current(const QString&op)const{
        if(op!="copy"&&op!="move"&&op!="link")return false;
        const auto next=capture(destination,paths());
        if(!next||next->destination!=destination||next->destinationDev!=destinationDev||
           next->destinationIno!=destinationIno||next->destinationMode!=destinationMode||
           next->entries.size()!=entries.size()||(op=="move"&&(!canMove||!next->canMove))||
           (op=="link"&&(!canLink||!next->canLink)))return false;
        for(qsizetype i=0;i<entries.size();++i)if(entries[i].identity!=next->entries[i].identity)return false;
        return true;
    }
    QJsonObject receipt(const QString&op)const{
        QJsonArray rows;for(const auto&e:entries)rows.append(QJsonObject{{"path",e.path},{"identity",e.identity}});
        return {{"op",op},{"destination",QJsonObject{{"path",destination},{"dev",destinationDev},
            {"ino",destinationIno},{"mode",destinationMode}}},{"sources",rows}};
    }
};

// Keep the exact directory inode alive until the receiving worker exits.
// Its independently opened destination is checked against this receipt,
// so neither path replacement nor inode reuse after consent can redirect
// an archive/Trash copy.
struct VirtualDropPin {
    QString path,dev,ino,mode,mount;
    int fd=-1;
    VirtualDropPin()=default;
    VirtualDropPin(const VirtualDropPin&)=delete;
    VirtualDropPin&operator=(const VirtualDropPin&)=delete;
    ~VirtualDropPin(){if(fd>=0)::close(fd);}
    bool matches(const struct stat&st)const{
        return S_ISDIR(st.st_mode)&&dev==QString::number(qulonglong(st.st_dev))&&
            ino==QString::number(qulonglong(st.st_ino))&&mode==QString::number(qulonglong(st.st_mode));
    }
    static QString mountId(int handle){
        QFile f("/proc/self/fdinfo/"+QString::number(handle));if(!f.open(QIODevice::ReadOnly))return {};
        // procfs reports a zero file size even when fdinfo has data.
        for(const auto&line:f.readAll().split('\n'))if(line.startsWith("mnt_id:")){
            bool ok=false;const auto id=line.mid(7).trimmed().toULongLong(&ok);return ok?QString::number(id):QString();}
        return {};
    }
    bool current()const{
        struct stat held{},named{};const auto native=QFile::encodeName(path);
        if(fd<0||mount.isEmpty()||::fstat(fd,&held)!=0||!matches(held)||mountId(fd)!=mount||
           QFileInfo(path).canonicalFilePath()!=path||::faccessat(AT_FDCWD,native.constData(),W_OK|X_OK,AT_EACCESS)!=0)return false;
        const int check=::open(native.constData(),O_PATH|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);if(check<0)return false;
        const bool same=::fstat(check,&named)==0&&matches(named)&&mountId(check)==mount;::close(check);return same;
    }
    static std::shared_ptr<VirtualDropPin> capture(const QString&dest){
        const auto path=QFileInfo(dest).canonicalFilePath();const auto native=QFile::encodeName(path);
        if(!path.startsWith('/')||QFile::decodeName(native)!=path)return {};
        auto p=std::make_shared<VirtualDropPin>();p->path=path;
        p->fd=::open(native.constData(),O_PATH|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);
        struct stat st{};if(p->fd<0||::fstat(p->fd,&st)!=0)return {};
        p->dev=QString::number(qulonglong(st.st_dev));p->ino=QString::number(qulonglong(st.st_ino));p->mode=QString::number(qulonglong(st.st_mode));p->mount=mountId(p->fd);
        return p->current()?p:std::shared_ptr<VirtualDropPin>{};
    }
    // Whole-item checked Move can use the durable cross-mount worker.
    // Descendant Move still requires the same actual mount.
    bool canMoveTrash(const QJsonArray&rows)const{
#if defined(STATX_MNT_ID)
        struct statx parent{};
        if(!current()||::statx(fd,"",AT_EMPTY_PATH|AT_SYMLINK_NOFOLLOW,STATX_MNT_ID,&parent)!=0||!(parent.stx_mask&STATX_MNT_ID))return false;
        QSet<QString> names;
        for(const auto&value:rows){
            const auto row=value.toObject();const auto stored=row["stored"].toString(),name=row["name"].toString();
            if(!row["relative"].isString()||name.isEmpty()||name=="."||name==".."||name.contains('/')||name.contains(QChar(0))||names.contains(name))return false;
            names.insert(name);
            const auto relative=row["relative"].toString();
            const auto root=LocalDropEntry::read(stored);
            if(!root||root->identity!=row["root"].toString())return false;
            QString memberPath=stored;
            if(!relative.isEmpty()){
                if(!root->directory||root->symlink)return false;
                for(const auto&part:relative.split('/'))if(part.isEmpty()||part=="."||part==".."||part.contains(QChar(0)))return false;
                if(relative.section('/',-1)!=name)return false;
                memberPath=QDir(stored).filePath(relative);
                const auto parentPath=QFileInfo(memberPath).absolutePath();const auto encodedParent=QFile::encodeName(parentPath);
                struct stat p{};
                if(QFileInfo(parentPath).canonicalFilePath()!=parentPath||::lstat(encodedParent.constData(),&p)!=0||
                   !S_ISDIR(p.st_mode)||p.st_uid!=::geteuid()||(p.st_mode&0022)||
                   ::faccessat(AT_FDCWD,encodedParent.constData(),W_OK|X_OK,AT_EACCESS)!=0)return false;
            }
            const auto source=LocalDropEntry::read(memberPath);
            if(!source||source->identity!=row["leaf"].toString())return false;
            struct statx member{};const auto native=QFile::encodeName(memberPath);
            if(::statx(AT_FDCWD,native.constData(),AT_SYMLINK_NOFOLLOW,STATX_MNT_ID,&member)!=0||
               !(member.stx_mask&STATX_MNT_ID)||(!relative.isEmpty()&&member.stx_mnt_id!=parent.stx_mnt_id))return false;
            const auto dest=QFile::encodeName(QDir(path).filePath(name));struct stat target{};
            if(::lstat(dest.constData(),&target)==0||errno!=ENOENT)return false;
        }
        return !rows.isEmpty();
#else
        Q_UNUSED(rows);return false;
#endif
    }
    QJsonObject receipt()const{return {{"path",path},{"dev",dev},{"ino",ino},{"mode",mode},{"mount",mount}};}
};
