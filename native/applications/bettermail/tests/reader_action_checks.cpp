// Small private Qt fixture; requires the two actual saved synthetic core
// projections, NEVER an arbitrary message or external URL.
#include "reader.hpp"
#include <QtTest/QTest>
#include <QtGui/QGlyphRun>
#include <cstdio>
#include <cmath>
#include <algorithm>

static QJsonObject readProjection(const QString &path) {
    QFile f(path);
    if(!f.open(QIODevice::ReadOnly)||f.size()>262144)return {};
    return QJsonDocument::fromJson(f.readAll()).object();
}
static void pump(){for(int i=0;i<3;++i)QApplication::processEvents(QEventLoop::AllEvents,20);}
static bool ready(MessageReader &reader) {
    QElapsedTimer elapsed;elapsed.start();
    while(!reader.printReady()&&elapsed.elapsed()<8000){pump();QThread::msleep(5);}
    return reader.printReady()&&!reader.openLinks()&&!reader.openExternalLinks();
}
struct DialogReceipt {
    QStringList urls;
    QTimer timer;
    DialogReceipt() {
        timer.setInterval(1);
        QObject::connect(&timer,&QTimer::timeout,[this]{
            auto *dialog=qobject_cast<QDialog *>(QApplication::activeModalWidget());
            if(!dialog)return;
            auto *preview=dialog->findChild<QPlainTextEdit *>();
            urls.push_back(preview?preview->toPlainText():QStringLiteral("unexpected modal"));
            dialog->reject(); // no external open, copy, clipboard or actual URL fetch
        });
        timer.start();
    }
};
static QPoint windowPoint(MessageReader &r,QPoint p){return r.windowHandle()->mapFromGlobal(r.viewport()->mapToGlobal(p));}
static void press(MessageReader &r,QPoint p){QTest::mousePress(r.windowHandle(),Qt::LeftButton,Qt::NoModifier,windowPoint(r,p));}
static void release(MessageReader &r,QPoint p){QTest::mouseRelease(r.windowHandle(),Qt::LeftButton,Qt::NoModifier,windowPoint(r,p));}
static void click(MessageReader &r,QPoint p){press(r,p);release(r,p);pump();}
struct Hit { QString href; QPoint inset,glyph; QRectF frame; bool valid=false; };
// Diagnostic only: every input is the fixed synthetic production-core JSON.
// Print the actual native table topology and fragment identities; no changes
// to admission logic or normal production logging.
static void dumpTables(QTextDocument &doc,const char *stage) {
    auto *lay=doc.documentLayout();
    std::printf("READER_CTA_DUMP %s doc=%.2fx%.2f margin=%.2f textWidth=%.2f\n",stage,double(doc.size().width()),double(doc.size().height()),double(doc.documentMargin()),double(doc.textWidth()));
    qsizetype ordinal=0;
    auto visit=[&](auto &&self,QTextFrame *frame)->void{
        if(auto *table=qobject_cast<QTextTable *>(frame)){
            const auto id=ordinal++;const auto format=table->format();const auto width=format.width();
            const auto r=lay->frameBoundingRect(table);
            std::printf("READER_CTA_TABLE %s ordinal=%lld rows=%d cols=%d children=%lld widthType=%d rawWidth=%.2f frame=%.2f,%.2f,%.2f,%.2f margins=%.2f,%.2f,%.2f,%.2f spacing=%.2f padding=%.2f\n",
                stage,static_cast<long long>(id),table->rows(),table->columns(),static_cast<long long>(table->childFrames().size()),int(width.type()),double(width.rawValue()),double(r.x()),double(r.y()),double(r.width()),double(r.height()),double(format.leftMargin()),double(format.rightMargin()),double(format.topMargin()),double(format.bottomMargin()),double(format.cellSpacing()),double(format.cellPadding()));
            for(int row=0;row<table->rows()&&row<3;++row)for(int col=0;col<table->columns()&&col<3;++col){
                auto cell=table->cellAt(row,col);const auto cf=cell.format().toTableCellFormat();
                std::printf("READER_CTA_CELL %s ordinal=%lld cell=%d,%d valid=%d pad=%.2f,%.2f,%.2f,%.2f border=%.2f,%.2f,%.2f,%.2f background=%s\n",
                    stage,static_cast<long long>(id),row,col,cf.isValid(),double(cf.topPadding()),double(cf.rightPadding()),double(cf.bottomPadding()),double(cf.leftPadding()),double(cf.topBorder()),double(cf.rightBorder()),double(cf.bottomBorder()),double(cf.leftBorder()),qPrintable(cf.background().color().name()));
                for(auto it=cell.begin();!it.atEnd();++it){
                    auto b=it.currentBlock();if(!b.isValid()){std::printf("READER_CTA_INVALID_BLOCK %s ordinal=%lld\n",stage,static_cast<long long>(id));continue;}
                    for(auto bit=b.begin();!bit.atEnd();++bit){
                        auto part=bit.fragment();if(!part.isValid())continue;
                        std::printf("READER_CTA_FRAGMENT %s ordinal=%lld pos=%d len=%d image=%d href=%s text=%s\n",
                            stage,static_cast<long long>(id),part.position(),part.length(),part.charFormat().isImageFormat(),qPrintable(part.charFormat().anchorHref()),qPrintable(part.text()));
                    }
                }
            }
        }
        for(auto *child:frame->childFrames())self(self,child);
    };visit(visit,doc.rootFrame());
    std::printf("READER_CTA_TABLE_COUNT %s count=%lld\n",stage,static_cast<long long>(ordinal));
}
static void dumpPlan(const MailReaderActions::Plan &plan,QTextDocument &actual) {
    std::printf("READER_CTA_PLAN nativeTables=%lld actions=%lld\n",static_cast<long long>(plan.tableCount),static_cast<long long>(plan.actions.size()));
    for(const auto &s:plan.actions)
        std::printf("READER_CTA_SPEC ordinal=%lld width=%d percent=%d href=%s label=%s\n",static_cast<long long>(s.ordinal),s.width,s.percent,qPrintable(s.href),qPrintable(s.label));
    // Inspect the exact planned native import in a disposable passive doc,
    // separate from the real MessageReader's already-admitted document.
    // This reveals the failclosed registration reason without changing it.
    PassiveDocument probe(nullptr);
    probe.setDefaultFont(actual.defaultFont());probe.setDefaultTextOption(actual.defaultTextOption());probe.setDocumentMargin(actual.documentMargin());probe.setTextWidth(actual.textWidth());
    probe.setHtml(plan.html);
    dumpTables(probe,"planned-import");
    const auto registered=MailReaderActions::registerTables(probe,plan);
    std::printf("READER_CTA_PLANNED_REGISTERED count=%lld expected=%lld\n",static_cast<long long>(registered.size()),static_cast<long long>(plan.actions.size()));
}
static QVector<Hit> inspect(MessageReader &reader) {
    QVector<Hit> result;
    const auto fail=[](const char *reason)->QVector<Hit>{std::printf("READER_CTA_INSPECT_FAIL %s\n",reason);return {};};
    auto *doc=dynamic_cast<PassiveDocument *>(reader.document());if(!doc)return fail("not-passive-document");
    auto *lay=doc->documentLayout();
    const auto size=doc->size();
    std::printf("READER_CTA_INSPECT_BEGIN viewport=%d doc=%.2fx%.2f actions=%lld\n",reader.viewport()->width(),double(size.width()),double(size.height()),static_cast<long long>(doc->readerActions().size()));
    dumpTables(*doc,"actual-reader");
    if(!std::isfinite(size.width())||size.width()>2048||size.height()>2048||size.width()<=0||size.height()<=0||size.width()>reader.viewport()->width()+2)return fail("document-size");
    QImage canvas(QSize(qCeil(size.width()),qCeil(size.height())),QImage::Format_ARGB32_Premultiplied);
    canvas.fill(Qt::transparent);QPainter painter(&canvas);doc->drawContents(&painter);painter.end();
    for(const auto &a:doc->readerActions()){
        Hit h;h.href=a.spec.href;
        if(!a.table)return fail("missing-registered-table");
        auto cursor=a.table->cellAt(0,0).firstCursorPosition();
        auto block=cursor.block();auto *layout=block.layout();if(!layout)return fail("missing-block-layout");
        auto line=layout->lineForTextPosition(cursor.position()-block.position());if(!line.isValid())return fail("missing-first-line");
        const auto blockBox=lay->blockBoundingRect(block);
        const QPointF origin(blockBox.left()+line.cursorToX(cursor.position()-block.position()),blockBox.top()+line.y());
        const QPointF delta=QPointF(reader.cursorRect(cursor).topLeft())-origin;
        const QRectF raw=lay->frameBoundingRect(a.table);
        const auto outer=MailReaderActions::outerRect(a.table);
        std::printf("READER_CTA_OUTER_RECT href=%s raw=%.2f,%.2f,%.2f,%.2f first=%.2f,%.2f nativeValid=%d collapse=%d\n",
            qPrintable(h.href),double(raw.x()),double(raw.y()),double(raw.width()),double(raw.height()),double(blockBox.x()),double(blockBox.y()),bool(outer),a.table->format().borderCollapse());
        if(!outer)return fail("native-outer-origin");
        const QRectF native=*outer;
        const QRectF viewport=native.translated(delta);
        std::printf("READER_CTA_NATIVE_BOUNDS href=%s native=%.2f,%.2f,%.2f,%.2f viewport=%.2f,%.2f,%.2f,%.2f delta=%.2f,%.2f\n",qPrintable(h.href),double(native.x()),double(native.y()),double(native.width()),double(native.height()),double(viewport.x()),double(viewport.y()),double(viewport.width()),double(viewport.height()),double(delta.x()),double(delta.y()));
        if(native.width()<40||native.height()<23||native.left()<0||native.right()>size.width()+1||native.bottom()>size.height()+1)return fail("native-frame-bounds");
        h.frame=viewport;
        QRectF glyphs;
        for(auto it=a.table->cellAt(0,0).begin();!it.atEnd();++it){
            auto b=it.currentBlock();if(!b.isValid())return fail("invalid-cell-block");
            const auto rect=lay->blockBoundingRect(b);
            for(auto bit=b.begin();!bit.atEnd();++bit){
                auto part=bit.fragment();if(!part.isValid()||part.charFormat().anchorHref()!=a.spec.href)continue;
                for(int i=0;i<part.length();++i){
                    const int offset=part.position()-b.position()+i;
                    const auto l=b.layout()->lineForTextPosition(offset);if(!l.isValid())return fail("invalid-glyph-line");
                    const qreal x=l.cursorToX(offset),z=l.cursorToX(offset+1);
                    QRectF glyph(rect.left()+qMin(x,z),rect.top()+l.y(),qAbs(z-x),l.height());
                    if(!glyph.isValid())continue;
                    glyphs=glyphs.united(glyph);
                    const QPoint point=(glyph.center()+delta).toPoint();
                    if(reader.anchorAt(point)==h.href)h.glyph=point;
                }
            }
        }
        std::printf("READER_CTA_GLYPH_BOUNDS href=%s glyph=%.2f,%.2f,%.2f,%.2f hit=%d,%d\n",qPrintable(h.href),double(glyphs.x()),double(glyphs.y()),double(glyphs.width()),double(glyphs.height()),h.glyph.x(),h.glyph.y());
        if(glyphs.isEmpty()||h.glyph.isNull()||native.width()-glyphs.width()<8||native.height()-glyphs.height()<6)return fail("glyph-hit-or-padding-bounds");
        // Observe actual painted padding, rather than inferring a CSS box
        // from a format. An outlined button needs real stroke paint on all
        // four measured frame edges, independent of interior text pixels.
        const auto matches=[&](int x,int y,QColor wanted){
            if(!canvas.rect().contains(x,y)||!wanted.isValid())return false;
            const QColor pixel=canvas.pixelColor(x,y);
            return pixel.alpha()>=220&&qAbs(pixel.red()-wanted.red())<=16&&
                qAbs(pixel.green()-wanted.green())<=16&&qAbs(pixel.blue()-wanted.blue())<=16;
        };
        const auto borderColor=[&](int side){
            const auto &b=a.spec.borders[side];
            return b.color.isValid()?b.color:a.spec.foreground.isValid()?a.spec.foreground:reader.palette().color(QPalette::Text);
        };
        const QColor color=a.spec.background.isValid()?a.spec.background:a.spec.foreground.isValid()?a.spec.foreground:reader.palette().color(QPalette::Text);
        int paint=0;
        const QRect bounds=native.toAlignedRect().intersected(canvas.rect());
        for(int y=bounds.top();y<=bounds.bottom();++y)for(int x=bounds.left();x<=bounds.right();++x){
            const QPointF p(x+0.5,y+0.5);
            // Filled actions must paint their specified fill. An outlined
            // action has no fill to count: its visible surface is the actual
            // specified side strokes, which can differ from the text color.
            // The independent four-edge longitudinal pixel proof below still
            // requires each border to paint at its exact measured location.
            bool surfacePaint=a.spec.background.isValid()&&matches(x,y,color);
            if(!a.spec.background.isValid()){
                for(int side=0;side<4&&!surfacePaint;++side){
                    if(a.spec.borders[side].width>0&&matches(x,y,borderColor(side)))surfacePaint=true;
                }
            }
            if(surfacePaint&&!glyphs.contains(p))++paint;
            if(!native.adjusted(2,2,-2,-2).contains(p)||glyphs.adjusted(-2,-2,2,2).contains(p))continue;
            const auto v=(p+delta).toPoint();
            if(reader.viewport()->rect().contains(v)&&reader.anchorAt(v).isEmpty()&&h.inset.isNull())h.inset=v;
        }
        std::printf("READER_CTA_PAD_PAINT href=%s color=%s pixels=%d inset=%d,%d\n",qPrintable(h.href),qPrintable(color.name()),paint,h.inset.x(),h.inset.y());
        if(paint<8||h.inset.isNull())return fail("paint-or-inset-hit");
        std::array<int,4> edgePixels{},edgeLengths{};
        if(!a.spec.background.isValid()) {
            // Each edge has its own bounded strip within ±3 pixels of the
            // native frame (AA/rounding only). Count unique longitudinal
            // coordinates, not aggregate area or text elsewhere in the box.
            for(int side=0;side<4;++side){
                if(a.spec.borders[side].width<1)return fail("outline-side-spec");
                const bool horizontal=side==0||side==2;
                const int first=horizontal?bounds.left()+3:bounds.top()+3;
                const int last=horizontal?bounds.right()-3:bounds.bottom()-3;
                const int edge=side==0?bounds.top():side==1?bounds.right():side==2?bounds.bottom():bounds.left();
                edgeLengths[side]=qMax(0,last-first+1);
                for(int along=first;along<=last;++along){
                    bool hit=false;
                    for(int d=-3;d<=3;++d){
                        const int x=horizontal?along:edge+d,y=horizontal?edge+d:along;
                        if(!glyphs.adjusted(-1,-1,1,1).contains(QPointF(x+0.5,y+0.5))&&matches(x,y,borderColor(side)))hit=true;
                    }
                    if(hit)++edgePixels[side];
                }
                // The exact outlined synthetic case is solid on every side.
                std::printf("READER_CTA_EDGE href=%s side=%d pixels=%d length=%d\n",qPrintable(h.href),side,edgePixels[side],edgeLengths[side]);
                if(edgeLengths[side]<8||edgePixels[side]*2<edgeLengths[side])return fail("outline-side-paint");
            }
        }
        h.valid=true;result.push_back(h);
        std::printf("READER_CTA_NATIVE %s viewport=%d frame=%.1fx%.1f glyph=%.1fx%.1f paddingPaint=%d edges=%d/%d,%d/%d,%d/%d,%d/%d\n",qPrintable(h.href),reader.viewport()->width(),double(native.width()),double(native.height()),double(glyphs.width()),double(glyphs.height()),paint,edgePixels[0],edgeLengths[0],edgePixels[1],edgeLengths[1],edgePixels[2],edgeLengths[2],edgePixels[3],edgeLengths[3]);
    }
    std::printf("READER_CTA_INSPECT_END count=%lld\n",static_cast<long long>(result.size()));
    return result;
}
// Exact bounded grammar emitted by Rust write_cta and write_layout_cell_cta,
// corresponding to single_cell_cta_preserves_typed_direction_and_line_height.
// Independent of any real message or arbitrary file.
static bool checkTypography(MessageReader &reader,DialogReceipt &dialogs) {
    struct Case { bool rtl, single; int height; bool percent; };
    for(const Case c: {Case{true,true,135,true},Case{true,true,32,false},
                       Case{false,true,150,true},Case{false,true,32,false},
                       Case{true,false,135,true},Case{false,false,32,false}}) {
        const QString prefix=c.single
            ?"display:inline-block;box-sizing:border-box;max-width:100%;vertical-align:middle;white-space:normal;overflow-wrap:anywhere;text-align:"
            :"display:block;box-sizing:border-box;max-width:100%;min-width:0;overflow-wrap:anywhere;white-space:normal;text-align:";
        const QString height=QString::number(c.height)+(c.percent?"%":"px");
        const QString body=c.rtl?QStringLiteral("מוצר <b>42</b>"):QStringLiteral("Product <b>42</b>");
        const QString anchor=QStringLiteral("<a href=\"https://example.org/action\"%1 style=\"%2%3;text-decoration:none;%4background-color:#0041d9;color:#ffffff;padding:10px 12px 10px 12px;line-height:%5;\">%6</a>")
            .arg(c.rtl?" dir=\"rtl\"":"",prefix,c.rtl?"right":"left",c.single?"width:200px;max-width:100%;":"flex:1 1 160px;",height,body);
        const QString rich=QStringLiteral("<p>Before typography</p>")+anchor+QStringLiteral("<p>After typography</p>");
        const auto plan=MailReaderActions::prepare(rich);
        if(plan.actions.size()!=1)return false;
        const auto &spec=plan.actions.front();
        const int expectedType=c.percent?QTextBlockFormat::ProportionalHeight:QTextBlockFormat::MinimumHeight;
        if(spec.rtl!=c.rtl||!spec.lineHeight||spec.lineHeight->value!=c.height||spec.lineHeight->type!=expectedType)return false;
        for(const QString &bad:QStringList{"99%","251%","9px","65px","calc(1px)","1em","135%;line-height:140%"}){
            auto refused=anchor;refused.replace("line-height:"+height+";","line-height:"+bad+";");
            if(!MailReaderActions::prepare(refused).actions.isEmpty())return false;
        }
        auto mixed=anchor;mixed.replace("<b>42</b>","<a href=\"https://example.org/other\">42</a>");
        if(!MailReaderActions::prepare(mixed).actions.isEmpty())return false;
        reader.display(QJsonObject{{"rich",rich}});if(!ready(reader))return false;
        QPointer<QTextDocument> doc(reader.document());
        for(const int width:{760,240,760}){
            reader.resize(width,720);pump();
            auto *passive=dynamic_cast<PassiveDocument *>(reader.document());
            if(!doc||doc!=reader.document()||!passive||passive->readerActions().size()!=1)return false;
            const auto &reg=passive->readerActions().front();if(!reg.table)return false;
            for(auto it=reg.table->cellAt(0,0).begin();!it.atEnd();++it){
                const auto block=it.currentBlock();if(!block.isValid())return false;
                const auto fmt=block.blockFormat();
                if(fmt.layoutDirection()!=(c.rtl?Qt::RightToLeft:Qt::LayoutDirectionAuto)||fmt.lineHeight()!=c.height||fmt.lineHeightType()!=expectedType)return false;
            }
            for(const QString sentinel: {QStringLiteral("Before typography"),QStringLiteral("After typography")}) {
                const auto cursor=doc->find(sentinel);
                if(cursor.isNull()||cursor.blockFormat().lineHeightType()!=QTextBlockFormat::SingleHeight)return false;
            }
            const auto hits=inspect(reader);
            if(hits.size()!=1||hits.front().href!=spec.href)return false;
            const auto &hit=hits.front();
            const auto before=dialogs.urls.size();
            click(reader,hit.inset);click(reader,hit.glyph);
            if(dialogs.urls.size()!=before+2||dialogs.urls[before]!=spec.href||dialogs.urls.back()!=spec.href)return false;
            const QPoint outside(qRound(hit.frame.center().x()),qCeil(hit.frame.bottom())+3);
            if(!reader.viewport()->rect().contains(outside)||!reader.anchorAt(outside).isEmpty())return false;
            click(reader,outside);
            if(dialogs.urls.size()!=before+2)return false;
        }
    }
    std::puts("READER_CTA_NATIVE_TYPED_RTL_LINE_HEIGHT_PASS");
    return true;
}
// Two distinct adjacent layout actions, not two independent documents.
// A formatting cursor must never cross into its neighboring action or text.
static bool checkAdjacentTypography(MessageReader &reader,DialogReceipt &dialogs) {
    const QString rich=QStringLiteral(
        "<p>Before adjacent typography</p>"
        "<div style=\"display:flex;flex-wrap:wrap;gap:8px;\">"
        "<a href=\"https://example.org/rtl\" dir=\"rtl\" style=\"display:block;box-sizing:border-box;max-width:100%;min-width:0;overflow-wrap:anywhere;white-space:normal;text-align:right;text-decoration:none;flex:1 1 160px;background-color:#0041d9;color:#ffffff;padding:10px 12px 10px 12px;line-height:135%;\">מוצר <b>42</b></a>"
        "<a href=\"https://example.org/ltr\" style=\"display:block;box-sizing:border-box;max-width:100%;min-width:0;overflow-wrap:anywhere;white-space:normal;text-align:left;text-decoration:none;flex:1 1 160px;background-color:#006633;color:#ffffff;padding:10px 12px 10px 12px;line-height:32px;\">Product <b>17</b></a>"
        "</div><p>After adjacent typography</p>");
    const auto fail=[](const char *reason){std::printf("READER_CTA_ADJACENT_FAIL %s\n",reason);return false;};
    const auto plan=MailReaderActions::prepare(rich);
    std::printf("READER_CTA_ADJACENT_PLAN actions=%lld tables=%lld\n",static_cast<long long>(plan.actions.size()),static_cast<long long>(plan.tableCount));
    if(plan.actions.size()!=2)return fail("plan-count");
    reader.display(QJsonObject{{"rich",rich}});if(!ready(reader))return fail("reader-not-ready");
    QPointer<QTextDocument> doc(reader.document());
    for(const int width:{760,240,760}){
        reader.resize(width,720);pump();
        auto *passive=dynamic_cast<PassiveDocument *>(reader.document());
        std::printf("READER_CTA_ADJACENT_STATE width=%d sameDoc=%d passive=%d actions=%lld\n",width,doc&&doc==reader.document(),bool(passive),passive?static_cast<long long>(passive->readerActions().size()):-1LL);
        if(!doc||doc!=reader.document()||!passive||passive->readerActions().size()!=2)return fail("native-registration-or-doc");
        const auto &actions=passive->readerActions();
        if(!actions[0].table||!actions[1].table||actions[0].table==actions[1].table)return fail("table-identity");
        for(int i=0;i<2;++i){
            const auto &a=actions[i];const bool rtl=i==0;
            const QString href=rtl?"https://example.org/rtl":"https://example.org/ltr";
            if(a.spec.href!=href||a.spec.rtl!=rtl)return fail("spec-owner");
            for(auto it=a.table->cellAt(0,0).begin();!it.atEnd();++it){
                const auto block=it.currentBlock();if(!block.isValid())return fail("invalid-block");
                const auto fmt=block.blockFormat();
                std::printf("READER_CTA_ADJACENT_FORMAT width=%d slot=%d href=%s pos=%d direction=%d height=%.2f type=%d expectedRTL=%d expectedHeight=%d expectedType=%d\n",width,i,qPrintable(a.spec.href),block.position(),int(fmt.layoutDirection()),double(fmt.lineHeight()),fmt.lineHeightType(),rtl,rtl?135:32,rtl?QTextBlockFormat::ProportionalHeight:QTextBlockFormat::MinimumHeight);
                if(fmt.layoutDirection()!=(rtl?Qt::RightToLeft:Qt::LayoutDirectionAuto)||
                   fmt.lineHeight()!=(rtl?135:32)||
                   fmt.lineHeightType()!=(rtl?QTextBlockFormat::ProportionalHeight:QTextBlockFormat::MinimumHeight))return fail("action-format");
            }
        }
        for(const QString sentinel:{QStringLiteral("Before adjacent typography"),QStringLiteral("After adjacent typography")}){
            const auto cursor=doc->find(sentinel);
            if(cursor.isNull())return fail("sentinel-missing");
            const auto fmt=cursor.blockFormat();
            std::printf("READER_CTA_ADJACENT_NEIGHBOR width=%d sentinel=%s pos=%d direction=%d height=%.2f type=%d\n",width,qPrintable(sentinel),cursor.position(),int(fmt.layoutDirection()),double(fmt.lineHeight()),fmt.lineHeightType());
            if(fmt.lineHeightType()!=QTextBlockFormat::SingleHeight||fmt.layoutDirection()==Qt::RightToLeft)return fail("neighbor-format");
        }
        const auto hits=inspect(reader);
        if(hits.size()!=2||hits[0].href==hits[1].href||hits[0].frame.intersects(hits[1].frame))return fail("hit-geometry");
        for(const auto &hit:hits){
            const auto before=dialogs.urls.size();click(reader,hit.inset);click(reader,hit.glyph);
            if(dialogs.urls.size()!=before+2||dialogs.urls[before]!=hit.href||dialogs.urls.back()!=hit.href)return fail("hit-owner");
        }
    }
    std::puts("READER_CTA_ADJACENT_TYPOGRAPHY_ISOLATION_PASS");
    return true;
}
// The Rust grammar only marks explicit RTL; an unmarked action may still
// contain naturally RTL text. Verify Qt resolves it from the actual glyphs,
// rather than treating unmarked text as LTR or inheriting another cell.
static bool checkNaturalRtlAuto(MessageReader &reader,DialogReceipt &dialogs) {
    const QString rich=QStringLiteral("<p>Before auto</p>"
        "<a href=\"https://example.org/auto\" style=\"display:inline-block;box-sizing:border-box;max-width:100%;vertical-align:middle;white-space:normal;overflow-wrap:anywhere;text-align:left;text-decoration:none;width:200px;max-width:100%;background-color:#0041d9;color:#ffffff;padding:10px 12px 10px 12px;\">שלום עולם</a>"
        "<p>After auto</p>");
    const auto plan=MailReaderActions::prepare(rich);
    if(plan.actions.size()!=1||plan.actions[0].rtl||plan.html.contains("dir=\"rtl\""))return false;
    reader.display(QJsonObject{{"rich",rich}});if(!ready(reader))return false;
    QPointer<QTextDocument> doc(reader.document());
    for(const int width:{760,240,760}){
        reader.resize(width,720);pump();
        auto *passive=dynamic_cast<PassiveDocument *>(reader.document());
        if(!doc||doc!=reader.document()||!passive||passive->readerActions().size()!=1)return false;
        const auto &reg=passive->readerActions().front();if(!reg.table)return false;
        const auto hits=inspect(reader);if(hits.size()!=1)return false;
        bool naturalRtl=false;
        for(auto it=reg.table->cellAt(0,0).begin();!it.atEnd();++it){
            const auto block=it.currentBlock();if(!block.isValid()||!block.layout())return false;
            if(block.blockFormat().layoutDirection()!=Qt::LayoutDirectionAuto||
               block.blockFormat().lineHeightType()!=QTextBlockFormat::SingleHeight)return false;
            // Qt 6.12 may return no runs from its no-range overload
            // on a document-managed layout even after a rendered frame.
            // The explicit real character range returned the actual RTL
            // shaped glyphs in the native diagnostic. Also require visual
            // ordering of the first and last logical Hebrew glyph centers.
            const int n=block.text().size();
            if(n<2)return false;
            auto *layout=block.layout();
            bool shapedRtl=false;
            for(const auto &run:layout->glyphRuns(0,n,QTextLayout::RetrieveAll))
                if(run.isRightToLeft()&&!run.glyphIndexes().isEmpty())shapedRtl=true;
            const auto first=layout->lineForTextPosition(0),last=layout->lineForTextPosition(n-1);
            if(!first.isValid()||!last.isValid()||qAbs(first.y()-last.y())>0.5)return false;
            const qreal firstCenter=(first.cursorToX(0)+first.cursorToX(1))/2;
            const qreal lastCenter=(last.cursorToX(n-1)+last.cursorToX(n))/2;
            if(!shapedRtl||!std::isfinite(firstCenter)||!std::isfinite(lastCenter)||firstCenter<=lastCenter)return false;
            std::printf("READER_CTA_NATURAL_BIDI width=%d first=%.2f last=%.2f exactAuto=%d shapedRtl=%d\n",width,double(firstCenter),double(lastCenter),block.blockFormat().layoutDirection()==Qt::LayoutDirectionAuto,shapedRtl);
            naturalRtl=true;
        }
        if(!naturalRtl)return false;
        for(const QString sentinel:{QStringLiteral("Before auto"),QStringLiteral("After auto")}){
            const auto cursor=doc->find(sentinel);
            if(cursor.isNull()||cursor.blockFormat().lineHeightType()!=QTextBlockFormat::SingleHeight||cursor.blockFormat().layoutDirection()==Qt::RightToLeft)return false;
        }
        const auto &hit=hits.front();const auto before=dialogs.urls.size();
        click(reader,hit.inset);click(reader,hit.glyph);
        if(dialogs.urls.size()!=before+2||dialogs.urls[before]!="https://example.org/auto"||dialogs.urls.back()!="https://example.org/auto")return false;
    }
    std::puts("READER_CTA_UNMARKED_RTL_AUTO_PASS");
    return true;
}
// Exact passive picture grammar, matching the Rust PicturePresentation output.
// No real mail, no remote source, no clipboard/external navigation.
static bool checkUnavailableLinkedImages(MessageReader &reader, DialogReceipt &dialogs) {
    const QString good=QStringLiteral("iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAEElEQVR4nGMQaPgARwzEcQBiUhgBrsojNwAAAABJRU5ErkJggg==");
    const QString bad=QStringLiteral("iVBORw0KGgo="); // signature only, no decodable pixels
    auto picture=[](const QString &src,const QString &alt) {
        return QStringLiteral("<img src=\"data:image/png;base64,%1\" alt=\"%2\" style=\"box-sizing:border-box;max-width:100%;height:auto;vertical-align:middle;width:120px;\">").arg(src,alt);
    };
    auto linked=[&](const QString &href,const QString &src,const QString &label) {
        return QStringLiteral("<a href=\"%1\">%2</a>").arg(href,picture(src,label));
    };
    const QString first=QStringLiteral("https://example.invalid/broken");
    const QString second=QStringLiteral("https://example.invalid/valid");
    const QString third=QStringLiteral("https://example.invalid/another");
    // Independently registered text-only actions must keep their actual native
    // table identity and href while an earlier picture is replaced by text.
    const QString buttonUrl=QStringLiteral("https://example.invalid/painted");
    const QString button=QStringLiteral("<a href=\"https://example.invalid/painted\" style=\"display:inline-block;box-sizing:border-box;max-width:100%;vertical-align:middle;white-space:normal;overflow-wrap:anywhere;text-align:left;text-decoration:none;width:200px;max-width:100%;background-color:#0041d9;color:#ffffff;padding:10px 12px 10px 12px;\">Actual action</a>");
    const QString rich=QStringLiteral("<p>Before</p><p>")+linked(first,bad,QStringLiteral("Open &amp; review"))+
        QStringLiteral("</p><p>")+linked(second,good,QStringLiteral("Valid picture"))+
        QStringLiteral("</p><p>")+linked(third,bad,QStringLiteral("Second label"))+
        QStringLiteral("</p><p>")+picture(bad,QStringLiteral("Not an action"))+
        QStringLiteral("</p>")+button+QStringLiteral("<p>After</p>");
    reader.display(QJsonObject{{"rich",rich}});
    if(!ready(reader)) return false;
    auto *doc=reader.document();
    const auto visible=doc->toPlainText();
    std::printf("READER_LINKED_IMAGE_LABEL_COUNTS broken=%lld second=%lld valid=%lld unlinked=%lld\n",
        static_cast<long long>(visible.count("Open & review")),static_cast<long long>(visible.count("Second label")),
        static_cast<long long>(visible.count("Valid picture")),static_cast<long long>(visible.count("Not an action")));
    if(visible.count("Open & review")!=1 || visible.count("Second label")!=1 ||
       visible.contains("Valid picture") || visible.contains("Not an action") ||
       !visible.contains("Before") || !visible.contains("After")) return false;
    bool validImage=false,unlinked=false;
    QImage validCached,missingCached;
    QUrl validUrl,missingUrl;
    for(auto block=doc->begin();block.isValid();block=block.next()){
        for(auto it=block.begin();!it.atEnd();++it){
            auto part=it.fragment();
            if(!part.isValid()||!part.charFormat().isImageFormat())continue;
            auto format=part.charFormat().toImageFormat();
            const auto imageAlt=format.stringProperty(QTextFormat::ImageAltText);
            if(imageAlt=="Valid picture"&&format.anchorHref()==second){
                validUrl=QUrl(format.name());
                validCached=doc->resource(QTextDocument::ImageResource,validUrl).value<QImage>();
                if(validCached.size()!=QSize(4,4))return false;
                validImage=true;
            }
            if(imageAlt=="Not an action"&&!format.isAnchor()){
                missingUrl=QUrl(format.name());
                missingCached=doc->resource(QTextDocument::ImageResource,missingUrl).value<QImage>();
                const QImage stock(QStringLiteral(":/qt-project.org/styles/commonstyle/images/file-16.png"));
                if(missingCached.isNull()||stock.isNull()||missingCached!=stock)return false;
                unlinked=true;
            }
        }
    }
    if(!validImage||!unlinked)return false;
    auto *passive=dynamic_cast<PassiveDocument *>(doc);
    if(!passive||passive->readerActions().size()!=1)return false;
    const auto &action=passive->readerActions().front();
    QPointer<QTextTable> table=action.table;
    if(!table||table->document()!=doc||action.spec.href!=buttonUrl)return false;
    const auto actual=inspect(reader);
    if(actual.size()!=1||actual.front().href!=buttonUrl)return false;
    const auto actionCount=dialogs.urls.size();
    click(reader,actual.front().inset);click(reader,actual.front().glyph);
    if(dialogs.urls.size()!=actionCount+2||dialogs.urls[actionCount]!=buttonUrl||
       dialogs.urls.back()!=buttonUrl||table!=action.table)return false;
    for(const auto &target: {std::pair{QStringLiteral("Open & review"),first},
                              std::pair{QStringLiteral("Second label"),third}}){
        auto cursor=doc->find(target.first);
        if(cursor.isNull()||!cursor.hasSelection())return false;
        // Exact link identity and actual native hit testing, not just toPlainText.
        cursor.setPosition(cursor.selectionStart());
        QPoint hit;
        for(int n=0;n<target.first.size();++n){
            auto next=cursor;next.movePosition(QTextCursor::NextCharacter);
            const auto a=reader.cursorRect(cursor),b=reader.cursorRect(next);
            const QPoint p((a.left()+b.left())/2,a.center().y());
            if(reader.anchorAt(p)==target.second){hit=p;break;}
            cursor=next;
        }
        if(hit.isNull())return false;
        const auto before=dialogs.urls.size();click(reader,hit);
        if(dialogs.urls.size()!=before+1||dialogs.urls.back()!=target.second)return false;
    }
    // The native action's existing registered table survives later relayout.
    reader.resize(360,720);pump();
    if(!table||table!=action.table||table->document()!=doc||action.spec.href!=buttonUrl)return false;
    // Loading both resources after actual paint/relayout must retrieve the
    // same decoded data and the stock missing-image object, not decode again.
    const auto stable=[&](const QUrl &url,const QImage &image) {
        const auto cached=doc->resource(QTextDocument::ImageResource,url).value<QImage>();
        return !cached.isNull()&&cached.cacheKey()==image.cacheKey();
    };
    if(!stable(validUrl,validCached)||!stable(missingUrl,missingCached))return false;
    std::puts("READER_LINKED_IMAGE_RESOURCE_CACHE_PASS");

    // A real synthetic wide image decoded in a narrow reader should not
    // become a permanently low-resolution cached result when it is widened.
    QImage pixels(640, 8, QImage::Format_RGB32);
    for(int x=0;x<pixels.width();++x)
        for(int y=0;y<pixels.height();++y)
            pixels.setPixelColor(x,y,x%2?QColor(Qt::white):QColor(Qt::black));
    QByteArray encoded;
    QBuffer buffer(&encoded);
    if(!buffer.open(QIODevice::WriteOnly)||!pixels.save(&buffer,"PNG"))return false;
    const QString data=QStringLiteral("data:image/png;base64,")+QString::fromLatin1(encoded.toBase64());
    const QUrl url(data);
    PassiveDocument sizing(nullptr);
    sizing.setUndoRedoEnabled(false);
    sizing.setTextWidth(240);
    sizing.setTypedHtml(QStringLiteral("<p><img src=\"%1\" alt=\"Wide synthetic picture\" style=\"box-sizing:border-box;max-width:100%;height:auto;vertical-align:middle;\"></p>").arg(data));
    auto narrow=sizing.resource(QTextDocument::ImageResource,url).value<QImage>();
    if(narrow.width()!=240)return false;
    sizing.setTextWidth(760);
    auto wide=sizing.resource(QTextDocument::ImageResource,url).value<QImage>();
    if(wide.size()!=pixels.size()||wide.pixelColor(0,0)!=pixels.pixelColor(0,0)||
       wide.pixelColor(1,0)!=pixels.pixelColor(1,0))return false;
    auto reused=sizing.resource(QTextDocument::ImageResource,url).value<QImage>();
    if(reused.cacheKey()!=wide.cacheKey())return false;
    std::puts("READER_LINKED_IMAGE_RESIZE_FIDELITY_PASS");

    // Exercise the actual production admission predicate, including exact
    // boundary, over-budget and unstable-resolution cases, without huge
    // images or on-disk allocation fixtures.
    using MailReaderRasterCache::canRetain;
    const auto bound=MailReaderRasterCache::MaxBytes;
    if(!canRetain(0,bound,true)||!canRetain(bound-1,1,true)||
       canRetain(bound-1,2,true)||canRetain(bound,1,true)||
       canRetain(bound+1,0,true)||canRetain(0,1,false)||
       canRetain(0,~quint64(0),true))return false;
    std::puts("READER_LINKED_IMAGE_CACHE_BUDGET_PASS");
    std::puts("READER_LINKED_IMAGE_NATIVE_FALLBACK_PASS");
    return true;
}
static bool checkDarkReader() {
    MessageReader reader;
    reader.resize(640, 480);
    reader.show();
    const QString html = QStringLiteral(
        "<p style=\"background-color:#ffffff;color:#000000;\">Block "
        "<span style=\"background-color:#f8f8f8;color:#222222;\">Inline #ffffff</span></p>"
        "<table style=\"background-color:#ffffff;color:#000000;\"><tr>"
        "<td style=\"background-color:#fefefe;color:#111111;\">Table cell</td></tr>"
        "<tr><td style=\"background-color:#226699;color:#ffffff;\">Tinted cell "
        "<span style=\"background-color:#774422;color:#ff8888;\">Accent</span></td></tr></table>"
        "<div style=\"box-sizing:border-box;max-width:100%;margin-left:auto;margin-right:auto;"
        "background-color:#ffffff;color:#000000;width:220px;max-width:100%;\">Frame</div>"
        "<a href=\"https://example.invalid/#ffffff\" style=\"display:inline-block;box-sizing:border-box;"
        "max-width:100%;vertical-align:middle;white-space:normal;overflow-wrap:anywhere;text-align:left;"
        "text-decoration:none;width:200px;max-width:100%;background-color:#ffffff;color:#000000;"
        "padding:10px 12px 10px 12px;\">Action</a>");
    auto light = reader.palette();
    light.setColor(QPalette::Base, Qt::white);
    light.setColor(QPalette::Text, Qt::black);
    auto dark = light;
    dark.setColor(QPalette::Base, QColor("#181818"));
    dark.setColor(QPalette::Text, QColor("#ececec"));
    dark.setColor(QPalette::Link, QColor("#1c47ab"));
    reader.setPalette(light);
    reader.display({{"rich", html}});
    const auto plain = reader.toPlainText();
    if (!plain.contains("Inline #ffffff")) return false;
    reader.setPalette(dark);
    for (int width : {640, 240, 640}) {
        reader.resize(width, 480);
        pump();
        auto doc = dynamic_cast<PassiveDocument *>(reader.document());
        if (!doc || doc->toPlainText() != plain || doc->readerActions().size() != 1) return false;
        const auto &action = doc->readerActions().first();
        if (action.spec.href != "https://example.invalid/#ffffff" ||
            action.table->cellAt(0,0).format().background() != dark.base()) return false;
        for (auto format : doc->allFormats()) {
            if (format.background().style() == Qt::SolidPattern && format.background() != dark.base()) return false;
        }
        const auto accent = doc->find("Accent").charFormat().foreground().color();
        if (accent != QColor("#ff8888") || (MailReaderColors::luminance(accent) + .05) /
            (MailReaderColors::luminance(dark.base().color()) + .05) < 4.5) return false;
        for (auto name : {"Block", "Inline", "Table cell", "Tinted cell", "Frame", "Action"}) {
            const auto cursor = doc->find(name);
            const auto foreground = cursor.charFormat().foreground();
            if (cursor.isNull() || (foreground.style() == Qt::SolidPattern &&
                MailReaderColors::luminance(foreground.color()) < .70)) return false;
        }
    }
    const QString raster = QStringLiteral("<img src=\"data:image/png;base64,iVBORw0KGgo=\"/>");
    const QString button = QStringLiteral("<a href=\"https://example.invalid/#ff8888\" "
        "style=\"display:block;background-color:#003366;color:#000000;\">"
        "<span style=\"background-color:#cc8800;color:#ffffff;\">Button</span></a>");
    const auto adapted = MailReaderColors::adapt(button + raster, dark);
    const QColor gray("#666666");
    const auto link = MailReaderColors::ink(QColor("#dddddd"), gray);
    if ((MailReaderColors::luminance(link) + .05) / (MailReaderColors::luminance(gray) + .05) < 4.5) return false;
    if (adapted.count("background-color:#003366;") != 2 || !adapted.endsWith(raster) ||
        !adapted.contains("https://example.invalid/#ff8888")) return false;
    reader.setPalette(light);
    if (reader.document()->find("Inline").charFormat().background().color() != QColor("#f8f8f8")) return false;
    reader.display({{"rich", html + QString(10000, 'x')}});
    reader.setPalette(dark);
    if (!ready(reader) || reader.document()->find("Inline").charFormat().background() != dark.base()) return false;
    reader.displayPlain("Plain #ffffff");
    reader.setPalette(light);
    if (reader.toPlainText() != "Plain #ffffff") return false;
    std::puts("READER_DARK_SURFACES_PASS");
    return true;
}

int main(int argc,char **argv) {
    QApplication app(argc,argv);
    if(argc==2&&QString::fromLocal8Bit(argv[1])=="--dark-only") return checkDarkReader()?0:13;
    if(argc==2&&QString::fromLocal8Bit(argv[1])=="--linked-image-fallback-only") {
        DialogReceipt dialogs;
        MessageReader reader;reader.resize(760,720);reader.show();reader.activateWindow();pump();
        return checkUnavailableLinkedImages(reader,dialogs)?0:12;
    }
    if(argc==2&&QString::fromLocal8Bit(argv[1])=="--adjacent-only") {
        DialogReceipt dialogs;
        MessageReader reader;reader.resize(760,720);reader.show();reader.activateWindow();pump();
        return checkAdjacentTypography(reader,dialogs)?0:10;
    }
    if(argc!=3||QString::fromLocal8Bit(argv[1])!="/fixture/single-message.json"||QString::fromLocal8Bit(argv[2])!="/fixture/adjacent-message.json")return 2;
    const auto single=readProjection(argv[1]),adjacent=readProjection(argv[2]);
    const auto singlePlan=MailReaderActions::prepare(single.value("rich").toString());
    const auto adjacentPlan=MailReaderActions::prepare(adjacent.value("rich").toString());
    if(singlePlan.actions.size()!=1||adjacentPlan.actions.size()!=2)return 3;
    // Ordinary anchors, mixed/linkless cells and data tables stay ordinary.
    if(!MailReaderActions::prepare("<p><a href=\"https://example.org/ordinary\">Ordinary</a></p>").actions.isEmpty())return 3;
    auto unsafe=single.value("rich").toString();unsafe.replace("https://example.org/go","javascript:alert(1)");
    if(!MailReaderActions::prepare(unsafe).actions.isEmpty())return 3;
    auto mixed=single.value("rich").toString();mixed.replace("Explore ","<a href=\"https://example.org/other\">Other</a> ");
    if(!MailReaderActions::prepare(mixed).actions.isEmpty())return 3;
    if(!MailReaderActions::prepare("<table><tr><td>"+single.value("rich").toString()+"</td></tr></table>").actions.isEmpty())return 3;
    std::puts("READER_CTA_PLAN_FENCES_PASS");
    DialogReceipt dialogs;
    MessageReader reader;reader.resize(760,720);reader.show();reader.activateWindow();pump();
    for(const auto *msg:{&single,&adjacent}){
        reader.display(*msg);if(!ready(reader))return 4;
        QPointer<QTextDocument> doc(reader.document());
        dumpPlan(msg==&single?singlePlan:adjacentPlan,*reader.document());
        for(const int width:{760,240,760}){
            reader.resize(width,720);pump();
            std::printf("READER_CTA_CASE %s width=%d\n",msg==&single?"single":"adjacent",width);
            const auto hits=inspect(reader);
            if(hits.size()!=(msg==&single?1:2)||!doc||doc!=reader.document()){std::printf("READER_CTA_FAIL inspect-size actual=%lld expected=%d sameDoc=%d\n",static_cast<long long>(hits.size()),msg==&single?1:2,doc&&doc==reader.document());return 5;}
            for(const auto &hit:hits){
                if(!hit.valid)return 5;
                const auto before=dialogs.urls.size();
                click(reader,hit.inset);
                if(dialogs.urls.size()!=before+1||dialogs.urls.back()!=hit.href){std::puts("READER_CTA_FAIL padding-preview");return 6;}
                click(reader,hit.glyph);
                if(dialogs.urls.size()!=before+2||dialogs.urls.back()!=hit.href){std::puts("READER_CTA_FAIL glyph-preview");return 6;}
                press(reader,hit.inset);
                QTest::mouseMove(reader.windowHandle(),windowPoint(reader,hit.inset+QPoint(QApplication::startDragDistance()+3,0)));
                release(reader,hit.inset);pump();
                if(dialogs.urls.size()!=before+2){std::puts("READER_CTA_FAIL drag-preview");return 6;}
            }
            // At least one real separable point outside all registered
            // frames and all ordinary link glyphs must not activate an action.
            QPoint outside;
            const auto region=hits.front().frame;
            for(const QPoint p:{QPoint(qRound(region.center().x()),qFloor(region.top())-3),
                                 QPoint(qRound(region.center().x()),qCeil(region.bottom())+3),
                                 QPoint(qFloor(region.left())-3,qRound(region.center().y())),
                                 QPoint(qCeil(region.right())+3,qRound(region.center().y()))}){
                if(!reader.viewport()->rect().contains(p)||!reader.anchorAt(p).isEmpty())continue;
                if(std::none_of(hits.begin(),hits.end(),[&](const Hit &h){return h.frame.adjusted(-1,-1,1,1).contains(p);})){outside=p;break;}
            }
            if(outside.isNull()){std::puts("READER_CTA_FAIL outside-probe");return 6;}
            auto count=dialogs.urls.size();
            click(reader,outside);
            if(dialogs.urls.size()!=count){std::puts("READER_CTA_FAIL outside-or-resize-preview");return 6;}
            std::printf("READER_CTA_OUTSIDE_NEGATIVE viewport=%d point=%d,%d\n",width,outside.x(),outside.y());
            // Between press and release, a real resize retires the gesture;
            // restoring the exact geometry still must not revive it.
            press(reader,hits.front().inset);
            reader.resize(width==760?240:760,720);pump();reader.resize(width,720);pump();
            release(reader,hits.front().inset);pump();
            if(dialogs.urls.size()!=count){std::puts("READER_CTA_FAIL outside-or-resize-preview");return 6;}
            // A selection appearing during the padding gesture must also
            // refuse the modal. Retain the normal selection afterwards.
            press(reader,hits.front().inset);
            auto chosen=reader.document()->find(msg==&single?"Explore now":"Yes");
            if(chosen.isNull()||!chosen.hasSelection())return 6;
            reader.setTextCursor(chosen);release(reader,hits.front().inset);pump();
            if(dialogs.urls.size()!=count||!reader.textCursor().hasSelection()){std::puts("READER_CTA_FAIL selection-preview");return 6;}
            chosen.clearSelection();reader.setTextCursor(chosen);
        }
        auto selected=reader.document()->find(msg==&single?"Explore now":"Yes");
        reader.setTextCursor(selected);
        auto origin=reader.capturePrint();if(!origin||!origin->hasSelection())return 7;
        reader.resize(240,720);pump();
        if(!reader.admitsPrint(*origin)||doc!=reader.document())return 7;
        reader.resize(760,720);pump();
        if(!reader.admitsPrint(*origin)||doc!=reader.document())return 7;
        selected.clearSelection();reader.setTextCursor(selected);
        auto hits=inspect(reader);if(hits.isEmpty())return 5;
        const auto before=dialogs.urls.size();
        press(reader,hits[0].inset);reader.display(msg==&single?adjacent:single);if(!ready(reader))return 4;
        release(reader,hits[0].inset);pump();
        if(dialogs.urls.size()!=before){std::puts("READER_CTA_FAIL stale-preview");return 8;}
    }
    if(!checkTypography(reader,dialogs))return 9;
    if(!checkAdjacentTypography(reader,dialogs))return 10;
    if(!checkNaturalRtlAuto(reader,dialogs))return 11;
    std::puts("READER_CTA_NATIVE_GLYPH_PADDING_SELECTION_STALE_PASS");
    return 0;
}
