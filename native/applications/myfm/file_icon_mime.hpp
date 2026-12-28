#pragma once
#include <QMimeType>
#include <QStringList>
#include <QByteArray>
#include <QIcon>
#include <QFileInfo>

namespace MyfmFileIcon {
inline QString refine(const QMimeType& ext,const QMimeType& content,const QByteArray& bytes) {
 const auto kind=content.name();
 const bool text=content.inherits("text/plain")||kind=="application/x-zerosize";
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
 const auto theme=QIcon::themeName();
 if(!theme.isEmpty())for(const auto& root:QIcon::themeSearchPaths()){
  const auto candidate=root+"/"+theme+"/mimetypes/64/"+name+".svg";
  if(QFileInfo::exists(candidate))return QIcon(candidate);
 }
 // Qt's dash-name fallback can be an unrelated generic application icon.
 // Only accept an exact theme icon; then try the MIME database's explicit
 // generic family before the ordinary document fallback.
 if(QIcon::hasThemeIcon(name))return QIcon::fromTheme(name);
 return {};
}
inline QIcon resolve(const QMimeType& type,const QIcon& fallback={}) {
 auto name=type.iconName();const auto key=type.name();
 if(key=="text/plain"||key=="application/octet-stream"||name=="text-x-generic"||name.isEmpty())name="text-plain";
 const auto exactIcon=exact(name);if(!exactIcon.isNull())return exactIcon;
 const auto family=exact(type.genericIconName());if(!family.isNull())return family;
 const auto document=exact("text-plain");return document.isNull()?fallback:document;
}
}
