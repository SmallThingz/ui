// Pure QtCore fixture for the actual production pin-batch contract.
// The caller models one outstanding read-only pin receipt; no USB, QProcess,
// native drag, filesystem operations or physical input is involved.
#include "../mtp_pin_preparation.hpp"
#include <QtGlobal>
#include <cstdio>
#include <cstdlib>
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr,"MTP_PIN_PREPARATION_FAILURE line %d: %s\n",__LINE__,#x); std::fflush(stderr); std::abort(); } } while (false)
using Batch = MtpPinPreparation;
using Next = Batch::Next;
static QJsonArray selection() {
    return {QJsonObject{{"uri","mtp:/99/1/3/41"}},
            QJsonObject{{"uri","mtp:/99/1/3/42"}},
            QJsonObject{{"uri","mtp:/99/1/3/43"}}};
}
static void revokedAfterPending(int mode) {
    bool held=true,revoked=false,route=true;
    quint64 gesture=91;
    Batch b(selection(),[&]{return held&&!revoked&&route&&gesture==91;});
    CHECK(b.next(true)==Next::Request && b.cursor()==0 && b.pinned().isEmpty());
    CHECK(b.current()["uri"].toString()=="mtp:/99/1/3/41");
    // Exactly one pin has been admitted but its reply is held. Release,
    // Escape, replacement press and route retirement all invalidate a drag.
    switch(mode) {
    case 0: held=false; break;
    case 1: revoked=true; break;
    case 2: ++gesture; break;
    case 3: route=false; break;
    default: qFatal("invalid test mode");
    }
    CHECK(b.next(true)==Next::Revoked);
    CHECK(b.accept(0,"101\n")); // late receipt for the exact issued request
    CHECK(b.next(true)==Next::Revoked && b.cursor()==1);
    const auto release=b.pinned();
    CHECK(release.size()==1 && release.at(0).toObject()["ticket"].toString()=="101");
    CHECK(release.at(0).toObject()["uri"].toString()=="mtp:/99/1/3/41");
    CHECK(!b.accept(0,"999")); // duplicate receipt cannot replace the first
    CHECK(b.pinned()==release);
    // Never publish/issue the second pin just because a new press is held.
    CHECK(!b.rows().at(1).toObject().contains("ticket"));
    CHECK(!b.rows().at(2).toObject().contains("ticket"));
}
int main() {
    for(int mode=0;mode<4;++mode) revokedAfterPending(mode);
    bool held=true;
    Batch valid(selection(),[&]{return held;});
    for(qsizetype i=0;i<3;++i) {
        CHECK(valid.next(true)==Next::Request && valid.cursor()==i);
        CHECK(valid.accept(i,QByteArray::number(200+i)));
    }
    CHECK(valid.next(true)==Next::Complete && valid.pinned()==valid.rows());
    held=false;
    CHECK(valid.next(true)==Next::Revoked); // after last receipt, before admission
    CHECK(valid.pinned().size()==3);
    Batch normal(selection()); // clipboard and delete still use route/session scope
    CHECK(normal.next(true)==Next::Request && normal.accept(0,"301"));
    CHECK(normal.next(false)==Next::ScopeChanged);
    CHECK(!normal.accept(1,"invalid") && !normal.accept(1,"0"));
    CHECK(normal.pinned().size()==1 && normal.pinned().at(0).toObject()["ticket"].toString()=="301");
    std::puts("MTP_PIN_PREPARATION_PASS release Escape new-gesture route late receipt exact cleanup valid full batch");
}
