#pragma once
#include <QMimeData>
namespace MyfmContextClipboard {
// Only offered formats are needed to construct a context menu; requesting
// external clipboard payloads here can synchronously block the UI on Wayland.
// An explicit Paste revalidates all content, ownership and destination rules.
inline bool mayOffer(const QMimeData* m,bool local,bool mtp,bool ownsPinned,
 const char* mtpPayload,const char* capability,const char* archive,const char* trash){
 if(!m)return false;
 if(mtp)return !m->hasFormat(mtpPayload)&&!m->hasFormat(capability)&&!m->hasFormat(archive)&&!m->hasFormat(trash)&&m->hasFormat("text/uri-list");
 if(!local)return false;
 if(m->hasFormat(mtpPayload)||m->hasFormat(capability))return ownsPinned||m->hasFormat(capability);
 return m->hasFormat(archive)||m->hasFormat(trash)||m->hasFormat("text/uri-list");
}
}
