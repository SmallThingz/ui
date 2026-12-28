#pragma once
#include <QMimeType>
#include <QStringList>
#include <QByteArray>
#include <QIcon>
#include <QIconEngine>
#include <QPainter>
#include <QPixmap>
#include <utility>

namespace MyfmFileIcon {
inline QString refine(const QMimeType& ext,const QMimeType& content,const QByteArray& bytes) {
 const auto kind=content.name();
 const bool text=kind=="text/plain";
 if(kind=="application/x-zerosize"&&ext.isValid()&&!ext.isDefault())return ext.name();
 if(text&&(ext.inherits("text/plain")||ext.name().startsWith("text/")||
    QStringList{"application/json","application/xml","application/javascript","application/x-shellscript","application/toml"}.contains(ext.name())))return ext.name();
 if(kind=="application/octet-stream"){
  if(bytes.contains('\0')&&ext.inherits("text/plain"))return kind;
  return ext.name();
 }
 // A bounded prefix identifies a container, not necessarily its specific
 // document/media type. Keep a narrower registered MIME subtype (OOXML,
 // ODF, EPUB, OLE, compressed tar, etc.) when that is all the evidence says.
 // An unrelated concrete sniff (e.g. PNG renamed to .txt) still wins.
 if(ext.isValid()&&!ext.isDefault()&&ext.inherits(kind))return ext.name();
 return kind;
}
inline QIcon exact(const QString& name) {
 if(name.isEmpty()||name.contains('/'))return {};
 // The selected theme's index and inheritance determine valid sizes/files.
 // Qt's dash-name fallback can be an unrelated generic application icon.
 // Only accept an exact theme icon; then try the MIME database's explicit
 // generic family before the ordinary document fallback.
 if(QIcon::hasThemeIcon(name))return QIcon::fromTheme(name);
 return {};
}
// No target probing. Overlay a theme-provided link emblem onto the already
// resolved file/folder icon, at the requested native size and state.
class LinkEngine final : public QIconEngine {
 QIcon base,emblem;
public:
 LinkEngine(QIcon file,QIcon mark):base(std::move(file)),emblem(std::move(mark)){}
 QIconEngine* clone()const override{return new LinkEngine(base,emblem);}
 void paint(QPainter*p,const QRect&rect,QIcon::Mode mode,QIcon::State state)override{
  base.paint(p,rect,Qt::AlignCenter,mode,state);
  const int side=qMax(1,qMin(rect.width(),rect.height())/3);
  emblem.paint(p,QRect(rect.left(),rect.bottom()-side+1,side,side),Qt::AlignCenter,mode,state);
 }
 QPixmap pixmap(const QSize&size,QIcon::Mode mode,QIcon::State state)override{
  QPixmap result(size);result.fill(Qt::transparent);QPainter painter(&result);paint(&painter,QRect(QPoint(),size),mode,state);return result;
 }
};
inline QIcon linked(const QIcon&base){
 if(!QIcon::hasThemeIcon("emblem-symbolic-link"))return base;
 const auto emblem=QIcon::fromTheme("emblem-symbolic-link");return emblem.isNull()?base:QIcon(new LinkEngine(base,emblem));
}
inline QIcon resolve(const QMimeType& type,const QIcon& fallback={}) {
 auto name=type.iconName();const auto key=type.name();
 if(key=="text/plain"||key=="application/octet-stream"||name=="text-x-generic"||name.isEmpty())name="text-plain";
 const auto exactIcon=exact(name);if(!exactIcon.isNull())return exactIcon;
 const auto family=exact(type.genericIconName());if(!family.isNull())return family;
 const auto document=exact("text-plain");return document.isNull()?fallback:document;
}
}
