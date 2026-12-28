#pragma once
#include <QByteArrayView>
#include <QString>
#include <QtEndian>
#include <sys/stat.h>
#include <limits>
#include <optional>

namespace myfm_trash {
// Validate lengths from the actual received bytes before allocating any
// sidecar/model buffer. Records are emitted in listing order, giving a
// cheap linear check against duplicate, unaligned or aliased offsets.
inline std::optional<qsizetype> packedListingLength(QByteArrayView packet){
    constexpr quint64 width=32;
    if(packet.size()<12||!packet.startsWith("MTR2"))return {};
    const auto len=qFromLittleEndian<quint32>(packet.data()+4);
    if(len%width||quint64(len)>quint64(packet.size()-12))return {};
    const auto count=qFromLittleEndian<quint32>(packet.data()+8+qsizetype(len));
    const quint64 records=quint64(count)*width;
    if(count>quint32(std::numeric_limits<int>::max())||quint64(len)>records||records>quint64(packet.size()-12-qsizetype(len)))return {};
    const auto*row=packet.data()+12+qsizetype(len);
    quint64 next=1;
    for(quint32 i=0;i<count;++i,row+=width){
        const auto id=qFromLittleEndian<quint32>(row+28);
        if(!id)continue;
        if(quint64(id)!=next||next-1+width>len)return {};
        next+=width;
    }
    if(next!=quint64(len)+1)return {};
    return qsizetype(len);
}
// MTR2 offset+1 identifies a fixed little-endian receipt. Size is the
// exact row's existing Entry.size, so the sidecar avoids duplicating it.
inline QString packedReceipt(QByteArrayView bytes,quint32 offset1,quint64 size,bool directory,bool symlink){
    constexpr qsizetype width=32;
    if(!offset1)return {};
    const auto offset=qsizetype(offset1-1);
    if(offset%width||offset>bytes.size()-width)return {};
    const auto*p=bytes.data()+offset;
    const auto dev=qFromLittleEndian<quint64>(p),ino=qFromLittleEndian<quint64>(p+8);
    const auto ctime=qFromLittleEndian<qint64>(p+16);
    const auto nsec=qFromLittleEndian<quint32>(p+24),mode=qFromLittleEndian<quint32>(p+28);
    const auto kind=mode&S_IFMT;
    if(!ino||nsec>=1000000000u||directory!=(kind==S_IFDIR)||symlink!=(kind==S_IFLNK)||(!directory&&!symlink&&kind!=S_IFREG))return {};
    return QStringLiteral("%1:%2:%3:%4:%5:%6").arg(dev).arg(ino).arg(ctime).arg(nsec).arg(size).arg(mode);
}
}
