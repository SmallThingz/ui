// Pure QtCore fixture of the production presentation receipt. No native
// drag, export, process, filesystem, compositor or device is involved.
#include "../archive_drag_presentation.hpp"
#include <cstdio>
#include <cstdlib>
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr,"ARCHIVE_DRAG_PRESENTATION_FAIL line %d: %s\n",__LINE__,#x); std::fflush(stderr); std::abort(); } } while(false)
int main() {
    ArchiveDragPresentation owner;
    const auto preparing=ArchiveDragPresentation::preparing();
    const auto first=owner.begin(QStringLiteral("12 items"));
    CHECK(owner.owns(first));
    const auto cancelled=owner.end(first,preparing);
    CHECK(cancelled && *cancelled==QStringLiteral("12 items") && !owner.current());
    CHECK(!owner.end(first,preparing)); // late completion after cancellation
    const auto second=owner.begin(QStringLiteral("Other folder"));
    CHECK(second!=first && !owner.end(first,preparing) && owner.owns(second));
    CHECK(!owner.end(second,QStringLiteral("Loading…")) && !owner.current()); // status belongs to newer navigation
    const auto third=owner.begin(QString());
    const auto empty=owner.end(third,preparing);
    CHECK(empty && empty->isEmpty()); // empty previous status is not a stale receipt
    const auto fourth=owner.begin(QStringLiteral("Current directory"));
    const auto ready=owner.end(fourth,preparing); // before native drag, including IgnoreAction
    CHECK(ready && *ready==QStringLiteral("Current directory") && !owner.current());
    std::puts("ARCHIVE_DRAG_PRESENTATION_PASS cancelled late receipt successor status replacement native terminal");
}
