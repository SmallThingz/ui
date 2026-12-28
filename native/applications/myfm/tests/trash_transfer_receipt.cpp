#include "../trash_transfer_receipt.hpp"
#include <QByteArray>
#include <QElapsedTimer>
#include <cassert>
#include <cstdio>
#include <cstring>
static QByteArray record(quint32 mode){QByteArray r(32,Qt::Uninitialized);qToLittleEndian<quint64>(21,r.data());qToLittleEndian<quint64>(quint64(1)<<40,r.data()+8);qToLittleEndian<qint64>(-12,r.data()+16);qToLittleEndian<quint32>(950000000,r.data()+24);qToLittleEndian<quint32>(mode,r.data()+28);return r;}
int main(){
 auto r=record(S_IFREG|0600);const auto expected=QStringLiteral("21:1099511627776:-12:950000000:4294967296:33152");assert(myfm_trash::packedReceipt(r,1,4294967296ull,false,false)==expected);assert(myfm_trash::packedReceipt(r,0,1,false,false).isEmpty());assert(myfm_trash::packedReceipt(r,2,1,false,false).isEmpty());assert(myfm_trash::packedReceipt(r,33,1,false,false).isEmpty());assert(myfm_trash::packedReceipt(r,1,1,true,false).isEmpty());assert(!myfm_trash::packedReceipt(record(S_IFDIR|0700),1,1,true,false).isEmpty());assert(!myfm_trash::packedReceipt(record(S_IFLNK|0777),1,1,false,true).isEmpty());assert(myfm_trash::packedReceipt(record(S_IFIFO|0600),1,1,false,false).isEmpty());auto joined=r+record(S_IFDIR|0700);assert(!myfm_trash::packedReceipt(joined,33,1,true,false).isEmpty());qToLittleEndian<quint32>(1000000000u,r.data()+24);assert(myfm_trash::packedReceipt(r,1,1,false,false).isEmpty());
 // Actual proportional packet over previous 8 MiB volume, zero files.
 constexpr quint32 count=262145,len=count*32;
 QByteArray packet(12+qsizetype(len)*2+count,'\0');auto*data=packet.data();std::memcpy(data,"MTR2",4);qToLittleEndian(len,data+4);qToLittleEndian(count,data+8+len);auto*rows=data+12+len;
 for(quint32 i=0;i<count;++i){qToLittleEndian<quint32>(i,rows+i*32+16);qToLittleEndian<quint32>(1,rows+i*32+20);qToLittleEndian<quint32>(i*32+1,rows+i*32+28);}
 std::memset(rows+len,'x',count);
 QElapsedTimer timer;timer.start();assert(myfm_trash::packedListingLength(packet)==len);const auto elapsed=timer.nsecsElapsed()/1e6;
 qToLittleEndian<quint32>(1,rows+32+28);assert(!myfm_trash::packedListingLength(packet));qToLittleEndian<quint32>(33,rows+32+28);
 qToLittleEndian<quint32>(34,rows+32+28);assert(!myfm_trash::packedListingLength(packet));qToLittleEndian<quint32>(33,rows+32+28);
 qToLittleEndian<quint32>(0xffffffffu,data+8+len);assert(!myfm_trash::packedListingLength(packet));qToLittleEndian(count,data+8+len);
 assert(!myfm_trash::packedListingLength(QByteArrayView(packet.data(),12+len)));qToLittleEndian<quint32>(len-1,data+4);assert(!myfm_trash::packedListingLength(packet));
 printf("TRASH_PACKED_RECEIPT_PASS exact fields and packet shape; %u rows %u receipt bytes accepted in %.3fms; aliases/truncation/overflow refused\n",count,len,elapsed);
}
