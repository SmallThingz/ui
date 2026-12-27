#pragma once
#include <QtWidgets>
#include <array>
#include <optional>
#include <cmath>

// ONLY receives the Rust reader's rebuilt passive HTML. Sender markup is
// never passed here. Still require its exact typed button grammar, an
// all-linked text body, and the exact imported table/URL/label identity.
// A renderer that cannot verify the projection keeps the old passive HTML.
namespace MailReaderActions {
struct Border { int width=0; QTextFrameFormat::BorderStyle style=QTextFrameFormat::BorderStyle_None; QColor color; };
struct LineHeight { int value; QTextBlockFormat::LineHeightTypes type; };
struct Spec {
    qsizetype ordinal=-1;
    QString href,label;
    int width=100;
    bool percent=true,rtl=false;
    std::optional<LineHeight> lineHeight;
    Qt::Alignment alignment=Qt::AlignLeft;
    QColor background,foreground;
    std::array<int,4> padding{6,12,6,12}; // native touchable minimum when sender omitted padding
    std::array<Border,4> borders;
};
struct Plan {
    QString html;
    QVector<Spec> actions;
    QVector<qsizetype> originalTableOrdinals;
    qsizetype tableCount=0;
};
struct Registered {
    QPointer<QTextTable> table;
    Spec spec;
};
inline std::optional<QString> decoded(QStringView text) {
    QString out;out.reserve(text.size());
    for(qsizetype i=0;i<text.size();) {
        if(text[i]!=u'&') {
            if(text[i]==u'<'||text[i]==u'>')return std::nullopt;
            out+=text[i++];continue;
        }
        bool known=false;
        for(const auto &e:std::array<std::pair<QStringView,QChar>,5>{{{u"&amp;",u'&'},{u"&lt;",u'<'},{u"&gt;",u'>'},{u"&quot;",u'"'},{u"&#39;",u'\''}}}) {
            if(text.sliced(i).startsWith(e.first)){out+=e.second;i+=e.first.size();known=true;break;}
        }
        if(!known)return std::nullopt;
    }
    return out;
}
inline std::optional<int> number(QStringView s,int low,int high,QStringView unit={}) {
    if(!s.endsWith(unit))return std::nullopt;
    s=s.first(s.size()-unit.size());
    if(s.isEmpty()||s.size()>3)return std::nullopt;
    for(const auto ch:s)if(ch<u'0'||ch>u'9')return std::nullopt;
    bool ok=false;const int n=s.toInt(&ok);
    if(!ok||n<low||n>high)return std::nullopt;
    return n;
}
inline std::optional<QColor> color(QStringView s) {
    if(s.size()!=7||s[0]!=u'#')return std::nullopt;
    for(auto ch:s.sliced(1))if(!((ch>=u'0'&&ch<=u'9')||(ch>=u'a'&&ch<=u'f')))return std::nullopt;
    return QColor(s.toString());
}
inline std::optional<Spec> opening(QStringView tag,qsizetype ordinal) {
    // Not ordinary links: forced exact ordered common prefix from write_cta
    // or write_layout_cell_cta. No arbitrary HTML attributes or CSS values.
    if(tag.size()>8192||!tag.startsWith(u"<a href=\"")||!tag.endsWith(u"\">"))return std::nullopt;
    const auto urlEnd=tag.indexOf(u'"',9);
    if(urlEnd<10)return std::nullopt;
    auto href=decoded(tag.sliced(9,urlEnd-9));
    if(!href||href->toUtf8().size()>2048)return std::nullopt;
    const auto url=QUrl(*href,QUrl::StrictMode);
    if(!url.isValid()||url.host().isEmpty()||!url.userInfo().isEmpty()||(url.scheme()!="https"&&url.scheme()!="http"))return std::nullopt;
    Spec spec;spec.ordinal=ordinal;spec.href=*href;
    auto rest=tag.sliced(urlEnd+1);
    if(rest.startsWith(u" dir=\"rtl\"")){spec.rtl=true;rest=rest.sliced(10);}
    if(!rest.startsWith(u" style=\"")||!rest.endsWith(u"\">"))return std::nullopt;
    rest=rest.sliced(8,rest.size()-10);
    constexpr QStringView one(u"display:inline-block;box-sizing:border-box;max-width:100%;vertical-align:middle;white-space:normal;overflow-wrap:anywhere;text-align:");
    constexpr QStringView cell(u"display:block;box-sizing:border-box;max-width:100%;min-width:0;overflow-wrap:anywhere;white-space:normal;text-align:");
    const bool single=rest.startsWith(one);
    if(!single&&!rest.startsWith(cell))return std::nullopt;
    rest=rest.sliced(single?one.size():cell.size());
    const auto alignEnd=rest.indexOf(u';');
    if(alignEnd<0)return std::nullopt;
    const auto alignment=rest.first(alignEnd);
    if(alignment==u"center")spec.alignment=Qt::AlignHCenter;
    else if(alignment==u"right")spec.alignment=Qt::AlignRight;
    else if(alignment!=u"left")return std::nullopt;
    rest=rest.sliced(alignEnd+1);
    constexpr QStringView decoration(u"text-decoration:none;");
    if(!rest.startsWith(decoration))return std::nullopt;
    rest=rest.sliced(decoration.size());
    if(single){spec.width=160;spec.percent=false;}
    bool surface=false,widthSet=false,flex=false;
    QSet<QString> seen;
    while(!rest.isEmpty()){
        const auto end=rest.indexOf(u';'),colon=rest.indexOf(u':');
        if(end<0||colon<1||colon>=end)return std::nullopt;
        const auto prop=rest.first(colon),val=rest.sliced(colon+1,end-colon-1);
        rest=rest.sliced(end+1);
        // Both table and cell may emit a side; the latter wins, matching CSS.
        if(seen.contains(prop.toString())&&!prop.startsWith(u"border-"))return std::nullopt;
        seen.insert(prop.toString());
        if(prop==u"flex"){if(single||val!=u"1 1 160px")return std::nullopt;flex=true;spec.width=160;spec.percent=false;}
        else if(prop==u"width"){
            if(!single||widthSet)return std::nullopt;
            spec.percent=val.endsWith(u"%");
            auto n=number(val,1,spec.percent?100:640,spec.percent?QStringView(u"%"):QStringView(u"px"));
            if(!n)return std::nullopt;spec.width=*n;widthSet=true;
        }else if(prop==u"max-width"){if(!single||!widthSet||val!=u"100%")return std::nullopt;}
        else if(prop==u"background-color"||prop==u"color"){
            auto c=color(val);if(!c)return std::nullopt;
            if(prop==u"background-color"){spec.background=*c;surface=true;}else spec.foreground=*c;
        }else if(prop==u"padding"){
            const auto sides=val.split(u' ');if(sides.size()!=4)return std::nullopt;
            for(int i=0;i<4;++i){auto n=number(sides[i],0,i%2?48:32,u"px");if(!n)return std::nullopt;spec.padding[i]=*n;}
            // Padding alone does not justify an invisible native hit surface.
        }else if(prop==u"padding-bottom"){
            auto n=number(val,0,64,u"px");if(!n)return std::nullopt;spec.padding[2]=*n;
        }else if(prop==u"border-radius"){
            if(!number(val,1,24,u"px"))return std::nullopt; // native table corners are square
        }else if(prop==u"border-top"||prop==u"border-right"||prop==u"border-bottom"||prop==u"border-left"){
            const int side=prop==u"border-top"?0:prop==u"border-right"?1:prop==u"border-bottom"?2:3;
            const auto values=val.split(u' ');if(values.size()!=3)return std::nullopt;
            auto n=number(values[0],1,4,u"px");if(!n)return std::nullopt;
            auto &b=spec.borders[side];b.width=*n;
            if(values[1]==u"solid")b.style=QTextFrameFormat::BorderStyle_Solid;
            else if(values[1]==u"dashed")b.style=QTextFrameFormat::BorderStyle_Dashed;
            else if(values[1]==u"dotted")b.style=QTextFrameFormat::BorderStyle_Dotted;
            else return std::nullopt;
            if(values[2]!=u"currentColor"){auto c=color(values[2]);if(!c)return std::nullopt;b.color=*c;}else b.color=QColor();
            surface=true;
        }else if(prop==u"margin-left"||prop==u"margin-right"){
            if(!single||!number(val,0,32,u"px"))return std::nullopt;
        }else if(prop==u"vertical-align"){
            if(single||(val!=u"top"&&val!=u"middle"&&val!=u"bottom"))return std::nullopt;
        }else if(prop==u"line-height"){
            const bool proportional=val.endsWith(u"%");
            auto n=proportional?number(val,100,250,u"%"):number(val,10,64,u"px");
            if(!n)return std::nullopt;
            // A CSS pixel line-height is a typographic minimum in the
            // native reader: larger glyphs must remain selectable/readable.
            spec.lineHeight=LineHeight{*n,proportional?QTextBlockFormat::ProportionalHeight:QTextBlockFormat::MinimumHeight};
        }else return std::nullopt;
    }
    if(!surface|| (single&&flex))return std::nullopt;
    return spec;
}
inline std::optional<QString> label(QStringView body) {
    // The writer emits escaped text and these span/style tags only. Bound the
    // candidate and reject unknown/nested action links, pictures, tables etc.
    if(body.size()>16384)return std::nullopt;
    QVector<QString> stack;
    QString text;
    qsizetype p=0;
    while(p<body.size()){
        auto end=body.indexOf(u'<',p);
        if(end<0)end=body.size();
        auto part=decoded(body.sliced(p,end-p));if(!part)return std::nullopt;
        text+=*part;
        if(end==body.size())break;
        const auto close=body.indexOf(u'>',end+1);if(close<0)return std::nullopt;
        const auto tag=body.sliced(end+1,close-end-1);p=close+1;
        if(tag==u"br"){text+=u' ';continue;}
        if(tag.startsWith(u"/")){
            if(stack.isEmpty()||stack.back()!=tag.sliced(1))return std::nullopt;stack.pop_back();continue;
        }
        if(tag==u"b"||tag==u"i"||tag==u"u"||tag==u"s"||tag==u"tt")stack.push_back(tag.toString());
        else if(tag.startsWith(u"span style=\"")&&tag.endsWith(u"\"")&&tag.size()<=1024) {
            // The only generated span properties. Local font name remains
            // bounded and punctuation-safe, no URLs or event attributes.
            const auto styles=tag.sliced(12,tag.size()-13).split(u';');
            for(const auto style:styles){
                if(style.isEmpty())continue;
                const auto colon=style.indexOf(u':');if(colon<1)return std::nullopt;
                const auto prop=style.first(colon),val=style.sliced(colon+1);
                if(prop==u"color"||prop==u"background-color"){if(!color(val))return std::nullopt;}
                else if(prop==u"font-size"){if(!number(val,70,250,u"%"))return std::nullopt;}
                else if(prop==u"font-weight"){if(!number(val,100,900))return std::nullopt;}
                else if(prop==u"font-family"){
                    if(val.size()>256)return std::nullopt;
                    for(auto ch:val)if(!ch.isLetterOrNumber()&&ch!=u' '&&ch!=u'-'&&ch!=u'\''&&ch!=u',')return std::nullopt;
                }else return std::nullopt;
            }
            stack.push_back("span");
        }else return std::nullopt;
        if(stack.size()>16)return std::nullopt;
    }
    if(!stack.isEmpty()||text.simplified().isEmpty())return std::nullopt;
    return text.simplified();
}
inline Plan prepare(const QString &input) {
    Plan plan;
    if(input.size()>4*1024*1024)return plan;
    QStringView text(input);
    qsizetype pos=0,last=0,tableDepth=0,anchorDepth=0;
    while((pos=text.indexOf(u'<',pos))>=0){
        qsizetype end=pos+1;QChar quote;
        for(;end<text.size();++end){
            const auto ch=text[end];
            if(!quote.isNull()){if(ch==quote)quote=QChar();}
            else if(ch==u'"'||ch==u'\'')quote=ch;
            else if(ch==u'>')break;
        }
        if(end==text.size())return {};
        const auto tag=text.sliced(pos,end-pos+1);
        if(tag.startsWith(u"<table ")||tag==u"<table>"){
            ++tableDepth;plan.originalTableOrdinals.push_back(plan.tableCount++);
        }else if(tag==u"</table>"){if(tableDepth==0)return {};--tableDepth;}
        else if(tag.startsWith(u"<a ")){
            if(tableDepth==0&&anchorDepth==0){
                if(auto spec=opening(tag,plan.tableCount)){
                    const auto close=text.indexOf(u"</a>",end+1);
                    if(close<0)return {};
                    const auto body=text.sliced(end+1,close-end-1);
                    if(auto value=label(body)){
                        spec->label=*value;
                        // Keep the original exact href (escaped) and all
                        // admitted text/emphasis; native cell owns the surface.
                        const auto urlEnd=tag.indexOf(u'"',9);
                        const auto rawHref=tag.sliced(9,urlEnd-9);
                        const auto align=spec->alignment==Qt::AlignHCenter?"center":spec->alignment==Qt::AlignRight?"right":"left";
                        const auto width=QString::number(spec->width)+(spec->percent?"%":"");
                        plan.html+=text.sliced(last,pos-last);
                        // QTextDocument's imported td direction can leak
                        // into the following native cell. Keep direction in
                        // the typed Spec and apply it only after registration.
                        plan.html+=QStringLiteral("<table width=\"%1\" cellspacing=\"0\" cellpadding=\"0\"><tr><td align=\"%2\"><a href=\"%3\" style=\"text-decoration:none;%4\">").arg(width,align,rawHref.toString(),spec->foreground.isValid()?QStringLiteral("color:%1;").arg(spec->foreground.name()):QString{});
                        plan.html+=body;
                        plan.html+=QStringLiteral("</a></td></tr></table>");
                        plan.actions.push_back(*spec);if(plan.actions.size()>64)return {};
                        ++plan.tableCount;last=pos=close+4;continue;
                    }
                }
            }
            ++anchorDepth;
        }else if(tag==u"</a>"){if(anchorDepth==0)return {};--anchorDepth;}
        pos=end+1;
    }
    if(tableDepth||anchorDepth||plan.actions.isEmpty())return {};
    plan.html+=text.sliced(last);
    return plan;
}
inline QVector<Registered> registerTables(QTextDocument &doc,const Plan &plan) {
    QVector<QTextTable *> tables;
    auto visit=[&](auto &&self,QTextFrame *frame)->void{
        if(auto *table=qobject_cast<QTextTable *>(frame))tables.push_back(table);
        for(auto *child:frame->childFrames())self(self,child);
    };visit(visit,doc.rootFrame());
    if(tables.size()!=plan.tableCount)return {};
    QVector<Registered> registered;
    for(const auto &spec:plan.actions){
        if(spec.ordinal<0||spec.ordinal>=tables.size())return {};
        auto *table=tables[spec.ordinal];const auto width=table->format().width();
        if(table->rows()!=1||table->columns()!=1||!table->childFrames().isEmpty()||
           width.type()!=(spec.percent?QTextLength::PercentageLength:QTextLength::FixedLength)||!qFuzzyCompare(width.rawValue(),qreal(spec.width)))return {};
        QString actual;
        const auto cell=table->cellAt(0,0);
        for(auto it=cell.begin();!it.atEnd();++it){
            const auto block=it.currentBlock();if(!block.isValid())return {};
            for(auto bit=block.begin();!bit.atEnd();++bit){
                const auto part=bit.fragment();if(!part.isValid())continue;
                const auto format=part.charFormat();
                if(format.isImageFormat()||format.anchorHref()!=spec.href)return {};
                actual+=part.text();
            }
            actual+=u' ';
        }
        if(actual.simplified()!=spec.label)return {};
        registered.push_back({table,spec});
    }
    return registered;
}
// Only for an exact registered one-cell CTA. Qt's document layout
// (observed 6.12) computes frameBoundingRect from firstPosition(), i.e.
// first-cell content origin including top/left padding/border, but returns
// the full frame size. That offsets the supposed outer box from actual
// paint. Compare the first block's layout origin as an additional fence;
// if another importer/layout returns actual outer origin already, keep it.
// Never infer a hit region for unknown native geometry.
inline std::optional<QRectF> outerRect(QTextTable *table) {
    if(!table||table->rows()!=1||table->columns()!=1||!table->childFrames().isEmpty())return std::nullopt;
    auto *doc=table->document();
    auto *lay=doc?doc->documentLayout():nullptr;
    if(!lay)return std::nullopt;
    const auto tf=table->format();
    if(tf.leftMargin()!=0||tf.rightMargin()!=0||tf.topMargin()!=0||tf.bottomMargin()!=0||tf.cellSpacing()!=0||tf.cellPadding()!=0)return std::nullopt;
    const auto cell=table->cellAt(0,0);
    if(!cell.isValid()||cell.rowSpan()!=1||cell.columnSpan()!=1)return std::nullopt;
    const auto cf=cell.format().toTableCellFormat();
    if(!cf.isValid())return std::nullopt;
    const auto block=cell.firstCursorPosition().block();
    if(!block.isValid()||!block.layout())return std::nullopt;
    const auto raw=lay->frameBoundingRect(table),first=lay->blockBoundingRect(block);
    const auto finite=[](const QRectF &r){return r.isValid()&&std::isfinite(r.x())&&std::isfinite(r.y())&&std::isfinite(r.width())&&std::isfinite(r.height());};
    if(!finite(raw)||!finite(first))return std::nullopt;
    const qreal factor=tf.borderCollapse()?qreal(.5):qreal(1);
    const QPointF inset(cf.leftPadding()+factor*cf.leftBorder(),cf.topPadding()+factor*cf.topBorder());
    if(!std::isfinite(inset.x())||!std::isfinite(inset.y())||inset.x()<0||inset.y()<0)return std::nullopt;
    const auto close=[](QPointF a,QPointF b){return qAbs(a.x()-b.x())<=qreal(1)&&qAbs(a.y()-b.y())<=qreal(1);};
    QRectF outer=raw;
    if(close(first.topLeft(),raw.topLeft()+inset)) {
        // Native layout already reported the outer origin.
    }else if(close(first.topLeft(),raw.topLeft())) {
        outer.translate(-inset);
    }else return std::nullopt;
    const auto size=doc->size();
    if(!finite(outer)||!std::isfinite(size.width())||!std::isfinite(size.height())||outer.left()<0||outer.top()<0||outer.right()>size.width()+1||outer.bottom()>size.height()+1)return std::nullopt;
    return outer;
}
inline void style(const QVector<Registered> &actions,qreal contentWidth,QColor fallback) {
    for(const auto &a:actions){
        if(!a.table)continue;
        const auto &s=a.spec;
        auto format=a.table->format();
        // Qt 6.12 places the styled cell frame after its left padding but
        // keeps the imported percentage width. Resolve width against the
        // current content area, reserving both horizontal native cell
        // insets and two rounding pixels. A fixed-size action stays fixed
        // unless the available content width constrains it.
        const auto pad=[&](int i){return qreal(qMax(s.padding[i],i%2?8:4));};
        const auto available=qMax<qreal>(1,contentWidth-pad(1)-pad(3)-s.borders[1].width-s.borders[3].width-2);
        const auto intended=s.percent?qMax<qreal>(1,contentWidth*s.width/100):qreal(s.width);
        const auto width=qMin(intended,available);
        constexpr auto type=QTextLength::FixedLength;
        if(format.width().type()!=type||!qFuzzyCompare(format.width().rawValue(),width)||format.leftMargin()!=0||format.rightMargin()!=0||format.cellSpacing()!=0||format.cellPadding()!=0){
            format.setWidth(QTextLength(type,width));format.setCellSpacing(0);format.setCellPadding(0);
            format.setLeftMargin(0);format.setRightMargin(0);
            a.table->setFormat(format);
        }
        auto cell=a.table->cellAt(0,0);auto cf=cell.format().toTableCellFormat();
        auto next=cf;
        // At least one native padding pixel, even if a filled/outlined
        // sender cell omitted explicit padding; never lose click affordance.
        next.setTopPadding(pad(0));next.setRightPadding(pad(1));next.setBottomPadding(pad(2));next.setLeftPadding(pad(3));
        if(s.background.isValid())next.setBackground(s.background);
        const auto brush=[&](int i){return QBrush(s.borders[i].color.isValid()?s.borders[i].color:(s.foreground.isValid()?s.foreground:fallback));};
        next.setTopBorder(s.borders[0].width);next.setRightBorder(s.borders[1].width);next.setBottomBorder(s.borders[2].width);next.setLeftBorder(s.borders[3].width);
        next.setTopBorderStyle(s.borders[0].style);next.setRightBorderStyle(s.borders[1].style);next.setBottomBorderStyle(s.borders[2].style);next.setLeftBorderStyle(s.borders[3].style);
        next.setTopBorderBrush(brush(0));next.setRightBorderBrush(brush(1));next.setBottomBorderBrush(brush(2));next.setLeftBorderBrush(brush(3));
        if(next!=cf)cell.setFormat(next);
        // Only registered exact action tables get native type formatting.
        // The Rust writer emits dir=rtl or no direction attribute (not
        // explicit LTR). Auto preserves Unicode bidi for unmarked text
        // instead of carrying another cell's RTL state or forcing LTR.
        const auto direction=s.rtl?Qt::RightToLeft:Qt::LayoutDirectionAuto;
        for(auto it=cell.begin();!it.atEnd();++it){
            const auto block=it.currentBlock();if(!block.isValid())continue;
            auto current=block.blockFormat(),wanted=current;
            wanted.setLayoutDirection(direction);
            if(s.lineHeight)wanted.setLineHeight(s.lineHeight->value,s.lineHeight->type);
            if(wanted!=current)QTextCursor(block).setBlockFormat(wanted);
        }
    }
}
} // namespace MailReaderActions
