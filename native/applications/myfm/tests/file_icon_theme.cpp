// Run with QT_QPA_PLATFORM=offscreen and a private, invocation-owned scratch
// directory. The synthetic theme has no dependency on user's actual theme.
#include <QApplication>
#include <QColor>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QIcon>
#include <QImage>
#include <QDebug>
#include <QStringList>
#include "file_icon_mime.hpp"

namespace {
bool writeFile(const QString&path,const QByteArray&body){
    if(!QDir().mkpath(QFileInfo(path).absolutePath()))return false;
    QFile f(path);return f.open(QIODevice::WriteOnly|QIODevice::NewOnly)&&f.write(body)==body.size();
}
bool svg(const QString&path,const QByteArray&color){
    return writeFile(path,"<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"64\" height=\"64\" viewBox=\"0 0 64 64\"><rect width=\"64\" height=\"64\" fill=\""+color+"\"/></svg>");
}
QColor color(const QIcon&icon){
    if(icon.isNull())return {};
    const auto image=icon.pixmap(64,64).toImage();
    return image.isNull()?QColor():image.pixelColor(image.width()/2,image.height()/2);
}
}
int main(int argc,char**argv){
    QApplication app(argc,argv);
    if(argc!=3||app.platformName()!="offscreen")return 1;
    const auto dir=QDir(QString::fromLocal8Bit(argv[1])).canonicalPath();
    if(dir.isEmpty()||!QDir(dir).entryList(QDir::AllEntries|QDir::Hidden|QDir::System|QDir::NoDotAndDotDot).isEmpty())return 2;
    const auto mode=QString::fromLocal8Bit(argv[2]);if(mode!="stock"&&mode!="resolver")return 3;
    const auto child=dir+"/myfm-index-child",parent=dir+"/myfm-index-parent";
    if(!writeFile(child+"/index.theme","[Icon Theme]\nName=Fixture Child\nDirectories=mimetypes/16\nInherits=myfm-index-parent\n\n[mimetypes/16]\nSize=16\nType=Fixed\nContext=MimeTypes\n")||
       !writeFile(parent+"/index.theme","[Icon Theme]\nName=Fixture Parent\nDirectories=mimetypes/32\n\n[mimetypes/32]\nSize=32\nType=Fixed\nContext=MimeTypes\n"))return 4;
    if(!svg(child+"/mimetypes/16/fixture-vnd-declared.svg","#e00000")||
       !svg(child+"/mimetypes/64/fixture-vnd-declared.svg","#0000e0")||
       !svg(parent+"/mimetypes/32/fixture-vnd-inherited.svg","#00e000")||
       !svg(child+"/mimetypes/64/fixture-vnd-inherited.svg","#e000e0")||
       !svg(child+"/mimetypes/16/fixture-vnd-prefix.svg","#e08000"))return 5;
    QIcon::setThemeSearchPaths({dir});QIcon::setFallbackSearchPaths({});QIcon::setFallbackThemeName("myfm-index-absent");QIcon::setThemeName("myfm-index-child");
    const QString declared="fixture-vnd-declared",inherited="fixture-vnd-inherited",missing="fixture-vnd-prefix-more-specific";
    const auto first=QIcon::fromTheme(declared),second=QIcon::fromTheme(inherited),fallback=QIcon::fromTheme(missing);
    qInfo().noquote()<<"STOCK declared"<<first.name()<<QIcon::hasThemeIcon(declared)<<color(first).name()
                     <<"inherited"<<second.name()<<QIcon::hasThemeIcon(inherited)<<color(second).name()
                     <<"missing"<<fallback.name()<<QIcon::hasThemeIcon(missing)<<fallback.isNull()<<color(fallback).name();
    if(color(first)!=QColor("#e00000")||color(second)!=QColor("#00e000")||!QIcon::hasThemeIcon(declared)||!QIcon::hasThemeIcon(inherited))return 6;
    if(mode=="stock"){qInfo()<<"THEME_INDEX_STOCK PASS size declaration/inheritance; inspect exact missing semantics above";return 0;}
    const auto ownFirst=MyfmFileIcon::exact(declared),ownSecond=MyfmFileIcon::exact(inherited),ownMissing=MyfmFileIcon::exact(missing);
    qInfo().noquote()<<"RESOLVER declared"<<color(ownFirst).name()<<"inherited"<<color(ownSecond).name()<<"missing-null"<<ownMissing.isNull();
    if(color(ownFirst)!=QColor("#e00000"))return 7; // undeclared 64px decoy must never win
    if(color(ownSecond)!=QColor("#00e000"))return 8; // inherit exact, don't bypass index.theme
    if(!ownMissing.isNull())return 9; // dash-prefix fallback isn't an exact icon
    qInfo()<<"THEME_INDEX_RESOLVER PASS declared size, ignored decoy, inherited exact, rejected weak name fallback";
}
