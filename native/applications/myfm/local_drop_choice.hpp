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
