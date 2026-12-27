#pragma once
#include <QtWidgets>
#include <optional>
#include <utility>

// QTextDocument does not implement width/auto margins on CSS divs. The
// core already emits passive, typed HTML: translate only its exact simple
// centered/right framed wrapper grammar into an equivalent native table.
// Do not translate sender markup, general layout/flex divs or nested tables.
namespace MailReaderFrames {
struct Spec {
    qsizetype ordinal;
    int width;
    bool percent;
    Qt::Alignment alignment;
    QColor background;
};
struct Plan {
    QString html;
    QVector<Spec> frames;
    qsizetype tableCount = 0;
};
struct Replacement {
    qsizetype start, openEnd, closeStart, end;
    QString opening;
    Spec spec;
};

inline std::optional<Spec> simpleFrame(QStringView tag, qsizetype ordinal) {
    constexpr QStringView prefix(u"<div style=\"");
    if (tag.size() > 1024 || !tag.startsWith(prefix) || !tag.endsWith(u"\">"))
        return std::nullopt;
    const auto style = tag.sliced(prefix.size(), tag.size()-prefix.size()-2);
    // Only the precise order produced by reader.rs table_css. The HTML is
    // typed upstream; this second narrow grammar prevents broad rewrites.
    static const QRegularExpression grammar(QStringLiteral(
        "^box-sizing:border-box;max-width:100%;margin-left:auto;margin-right:(auto|0);"
        "(?:background-color:(#[0-9a-f]{6});color:#[0-9a-f]{6};)?"
        "(?:border-top:[1-4]px (?:solid|dashed|dotted) (?:#[0-9a-f]{6}|currentColor);)?"
        "(?:border-right:[1-4]px (?:solid|dashed|dotted) (?:#[0-9a-f]{6}|currentColor);)?"
        "(?:border-bottom:[1-4]px (?:solid|dashed|dotted) (?:#[0-9a-f]{6}|currentColor);)?"
        "(?:border-left:[1-4]px (?:solid|dashed|dotted) (?:#[0-9a-f]{6}|currentColor);)?"
        "(?:border-radius:(?:[1-9]|1[0-9]|2[0-4])px;)?"
        "width:([1-9][0-9]{0,2})(px|%);max-width:100%;$"));
    const auto match = grammar.match(style.toString());
    if (!match.hasMatch() || (match.captured(2).isEmpty() &&
        !style.contains(u"border-top:") && !style.contains(u"border-right:") &&
        !style.contains(u"border-bottom:") && !style.contains(u"border-left:") &&
        !style.contains(u"border-radius:"))) return std::nullopt;
    const auto width = match.captured(3).toInt();
    const bool percent = match.captured(4) == "%";
    if (width > (percent ? 100 : 640)) return std::nullopt;
    return Spec{ordinal,width,percent,match.captured(1)=="auto"?Qt::AlignHCenter:Qt::AlignRight,
        QColor(match.captured(2))};
}

inline Plan prepare(const QString &input) {
    Plan result;
    if (input.size() > 4*1024*1024) return result;
    const QStringView text(input);
    QVector<Replacement> replacements;
    qsizetype pos=0,divDepth=0,tableDepth=0;
    std::optional<Replacement> pending;
    while ((pos=text.indexOf(u'<',pos)) >= 0) {
        if (text.sliced(pos).startsWith(u"<!--")) {
            const auto end=text.indexOf(u"-->",pos+4);
            if (end<0) return {};
            pos=end+3;
            continue;
        }
        // Skip quoted attributes (data images and URL text included); no
        // regex over document-sized attribute values or escaped text.
        qsizetype end=pos+1;
        QChar quote;
        for (;end<text.size();++end) {
            const auto c=text[end];
            if (!quote.isNull()) { if (c==quote) quote=QChar(); }
            else if (c==u'"'||c==u'\'') quote=c;
            else if (c==u'>') break;
        }
        if (end==text.size()) return {};
        const auto tag=text.sliced(pos,end-pos+1);
        if (tag.startsWith(u"<table ") || tag==u"<table>") {
            pending.reset(); // a candidate containing a data table stays unchanged
            ++tableDepth;
            ++result.tableCount;
        } else if (tag==u"</table>") {
            if (tableDepth==0) return {};
            --tableDepth;
        } else if (tag.startsWith(u"<div ") || tag==u"<div>") {
            if (divDepth==0 && tableDepth==0) {
                if (auto spec=simpleFrame(tag,result.tableCount+replacements.size())) {
                    const auto style=tag.sliced(12,tag.size()-14);
                    const QString align=spec->alignment==Qt::AlignHCenter?"center":"right";
                    const auto width=QString::number(spec->width)+(spec->percent?"%":"");
                    QString opening=QStringLiteral("<table cellspacing=\"0\" cellpadding=\"0\" align=\"%1\" width=\"%2\" style=\"%3\"><tr><td>")
                        .arg(align,width,style.toString());
                    pending=Replacement{pos,end+1,0,0,std::move(opening),*spec};
                }
            } else pending.reset(); // nested div/flex/CTA is outside this narrow mapping
            ++divDepth;
        } else if (tag==u"</div>") {
            if (divDepth==0) return {};
            --divDepth;
            if (divDepth==0 && pending) {
                pending->closeStart=pos;
                pending->end=end+1;
                replacements.push_back(std::move(*pending));
                pending.reset();
                if (replacements.size()>64) return {};
            }
        }
        pos=end+1;
    }
    if (divDepth!=0||tableDepth!=0||pending) return {};
    if (replacements.isEmpty()) return {};
    result.html.reserve(input.size()+replacements.size()*96);
    pos=0;
    for (const auto &r:replacements) {
        result.html+=text.sliced(pos,r.start-pos);
        result.html+=r.opening;
        result.html+=text.sliced(r.openEnd,r.closeStart-r.openEnd);
        result.html+=QStringLiteral("</td></tr></table>");
        result.frames.push_back(r.spec);
        pos=r.end;
    }
    result.html+=text.sliced(pos);
    result.tableCount+=replacements.size();
    return result;
}

struct Registered {
    QPointer<QTextTable> table;
    Spec spec;
};

inline QVector<Registered> registerTables(QTextDocument &document,const Plan &plan) {
    QVector<QTextTable *> tables;
    // Only on import. The table order is the passive source's preorder;
    // require exact native count and table shape/typed original width.
    auto visit = [&](auto &&self,QTextFrame *frame)->void {
        if (auto *table=qobject_cast<QTextTable *>(frame)) tables.push_back(table);
        for(auto *child:frame->childFrames()) self(self,child);
    };
    visit(visit,document.rootFrame());
    QVector<Registered> out;
    if (tables.size()!=plan.tableCount) return out;
    for(const auto &spec:plan.frames) {
        if (spec.ordinal<0||spec.ordinal>=tables.size()) return {};
        auto *table=tables[spec.ordinal];
        const auto width=table->format().width();
        if (table->rows()!=1||table->columns()!=1||
            width.type()!=(spec.percent?QTextLength::PercentageLength:QTextLength::FixedLength)||
            !qFuzzyCompare(width.rawValue(),qreal(spec.width))) return {};
        out.push_back({table,spec});
    }
    return out;
}

inline void resize(const QVector<Registered> &frames,qreal contentWidth) {
    // Keep a small rounding/border allowance at the constrained edge.
    const qreal available=qMax<qreal>(1,contentWidth-2);
    for(const auto &frame:frames) {
        if (!frame.table) continue;
        auto format=frame.table->format();
        const auto type=frame.spec.percent?QTextLength::PercentageLength:QTextLength::FixedLength;
        const auto value=frame.spec.percent?qreal(frame.spec.width):qMin<qreal>(frame.spec.width,available);
        const auto prior=format.width();
        const bool backgroundMatches=!frame.spec.background.isValid()||
            format.background()==QBrush(frame.spec.background);
        const bool marginsMatch=qFuzzyIsNull(format.leftMargin())&&qFuzzyIsNull(format.rightMargin());
        if (prior.type()==type&&qFuzzyCompare(prior.rawValue(),value)&&format.alignment()==frame.spec.alignment&&backgroundMatches&&marginsMatch) continue;
        format.setWidth(QTextLength(type,value));
        format.setAlignment(frame.spec.alignment);
        // Qt imports the generated CSS auto margins as native pixel insets
        // (37px each in 6.12.1). Native alignment already places this exact
        // registered table; those insets must not shrink its interior.
        format.setLeftMargin(0);
        format.setRightMargin(0);
        if (!backgroundMatches) format.setBackground(QBrush(frame.spec.background));
        frame.table->setFormat(format);
    }
}
}
