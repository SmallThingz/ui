#pragma once
#include <QtWidgets>
#include <cmath>
#include <utility>

// A native QDrag owns one compact pixmap. Snapshot only the pressed item
// and any already-rendered thumbnail; never capture the view or start a
// decoder, enumerate selected items, or keep another per-item image cache.
namespace MyfmDragAppearance {
struct Item { QIcon icon; QString name; QPixmap thumbnail; };
inline QString singleLineName(QString name) {
    // Keep source filename semantics in MIME/model, but the ghost is one
    // readable line. Ignore directional override/control characters that
    // could obscure the displayed suffix; preserve ordinary Unicode/ZWJ.
    constexpr qsizetype limit=512;
    if(name.size()>limit){
        constexpr qsizetype head=limit/2,tail=limit-head-1;
        const auto last=name.at(head-1);
        const auto first=name.at(name.size()-tail);
        const auto left=name.left(last.isHighSurrogate()?head-1:head);
        const auto right=name.right(first.isLowSurrogate()?tail-1:tail);
        name=left+QChar(0x2026)+right;
    }
    for(auto& c:name){
        const auto u=c.unicode();
        if(c.isSpace()||c.category()==QChar::Other_Control||
           (u>=0x202a&&u<=0x202e)||(u>=0x2066&&u<=0x2069))c=QChar(' ');
    }
    return name.trimmed();
}
inline Item representative(const QAbstractItemView&view,const QModelIndex&pressed,QPixmap thumbnail={}) {
    Item item;
    if(pressed.isValid()&&pressed.model()==view.model()){
        const auto index=pressed.siblingAtColumn(0);
        item.icon=qvariant_cast<QIcon>(index.data(Qt::DecorationRole));
        item.name=index.data(Qt::DisplayRole).toString();
        item.thumbnail=std::move(thumbnail);
    }
    if(item.icon.isNull())item.icon=view.style()->standardIcon(QStyle::SP_FileIcon,nullptr,&view);
    return item;
}
inline QString badgeText(qsizetype count) {
    if(count<=1)return {};
    return count<=999?QString::number(qlonglong(count)):QStringLiteral("999+");
}
struct Visual { QPixmap pixmap; QPoint hotspot; };
inline Visual render(const Item&item,const QPalette&palette,QFont font,int requested,qreal dpr,
                     qsizetype itemCount,Qt::LayoutDirection direction=Qt::LeftToRight) {
    const int edge=qBound(32,requested,48);
    // Keep real font metrics and system text scaling, while bounding a
    // pathological size so a drag cannot allocate an entire window.
    font.setWeight(QFont::DemiBold);
    if(QFontMetrics(font).height()>32)font.setPixelSize(24);
    else if(QFontMetrics(font).height()<12)font.setPixelSize(12);
    const QFontMetrics fm(font);
    QFont badgeFont=font;badgeFont.setWeight(QFont::DemiBold);
    if(QFontMetrics(badgeFont).height()>24)badgeFont.setPixelSize(19);
    const QFontMetrics bm(badgeFont);
    const auto name=singleLineName(item.name);
    const auto display=name.isEmpty()?QObject::tr("Item"):name;
    const auto count=badgeText(itemCount);
    constexpr int pointer=12,pad=7,gap=7,trail=4,slotExtra=5;
    const int labelWidth=qBound(34,fm.horizontalAdvance(display),152);
    const int badgeWidth=count.isEmpty()?0:qBound(18,bm.horizontalAdvance(count)+10,68);
    const int innerHeight=qMax(edge+slotExtra,fm.height()+4);
    const int cardWidth=2*pad+edge+slotExtra+gap+labelWidth+(badgeWidth?gap+badgeWidth:0);
    const int cardHeight=2*pad+innerHeight;
    const QSize logical(pointer+cardWidth+trail,pointer+cardHeight+trail);
    const qreal scale=std::isfinite(dpr)?qBound(qreal(.5),dpr,qreal(4)):qreal(1);
    QPixmap pixmap(int(std::ceil(logical.width()*scale)),int(std::ceil(logical.height()*scale)));
    pixmap.setDevicePixelRatio(scale);pixmap.fill(Qt::transparent);
    QPainter painter(&pixmap);
    const QRect card(pointer,pointer,cardWidth,cardHeight);
    const auto mapped=[&](QRect r){return QStyle::visualRect(direction,card,r);};
    // Sharp palette-native card, transparent cursor margin. The outline
    // is a faint separation from arbitrary target content, not a selection
    // tint. Keep text on a solid-enough palette surface for legibility.
    auto surface=palette.color(QPalette::Window);surface.setAlpha(248);
    auto line=palette.color(QPalette::Mid);line.setAlpha(165);
    painter.fillRect(card,surface);
    painter.setPen(QPen(line,1));painter.setBrush(Qt::NoBrush);
    painter.drawRect(card.adjusted(0,0,-1,-1));
    const QRect slot(card.left()+pad,card.center().y()-innerHeight/2,edge+slotExtra,innerHeight);
    const QRect leading(slot.left(),slot.center().y()-edge/2+2,edge,edge);
    const QRect preview=mapped(leading);
    if(!count.isEmpty()){
        // A compact stack cue behind the single representative, not
        // additional selected-item thumbnail allocations.
        const auto tile=[&](int offset){
            const QRect stack=mapped(leading.translated(offset,-offset));
            painter.fillRect(stack,palette.color(QPalette::Base));
            painter.setPen(QPen(line,1));painter.drawRect(stack.adjusted(0,0,-1,-1));
        };
        tile(5);tile(2);
    }
    if(!item.thumbnail.isNull()){
        // QPixmap copies are implicit shares; draw the already-rendered
        // source once, retaining aspect ratio without a scaled duplicate.
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        const QSizeF native=item.thumbnail.deviceIndependentSize();
        const QSizeF size=native.scaled(QSizeF(preview.size()),Qt::KeepAspectRatio);
        QRectF dest(QPointF(),size);dest.moveCenter(QRectF(preview).center());
        painter.drawPixmap(dest,item.thumbnail,QRectF(item.thumbnail.rect()));
    }else if(!item.icon.isNull()){
        item.icon.paint(&painter,preview,Qt::AlignCenter,QIcon::Normal,QIcon::Off);
    }else{
        // Platform theme can supply no icon. Retain the vector page as the
        // last fallback without file access or screen capture.
        const qreal unit=edge/32.0;const QPointF o=preview.topLeft();
        QPainterPath page;page.moveTo(o+QPointF(7*unit,3*unit));page.lineTo(o+QPointF(20*unit,3*unit));
        page.lineTo(o+QPointF(25*unit,8*unit));page.lineTo(o+QPointF(25*unit,29*unit));
        page.lineTo(o+QPointF(7*unit,29*unit));page.closeSubpath();
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(QPen(palette.color(QPalette::Text),qMax(qreal(1),unit)));
        painter.setBrush(palette.color(QPalette::Base));painter.drawPath(page);
        painter.drawLine(o+QPointF(20*unit,3*unit),o+QPointF(20*unit,8*unit));
        painter.drawLine(o+QPointF(20*unit,8*unit),o+QPointF(25*unit,8*unit));
        painter.setRenderHint(QPainter::Antialiasing,false);
    }
    const QRect label=mapped(QRect(slot.right()+1+gap,card.top()+pad,labelWidth,innerHeight));
    painter.setFont(font);painter.setPen(palette.color(QPalette::WindowText));
    painter.drawText(label,int(QStyle::visualAlignment(direction,Qt::AlignLeft|Qt::AlignVCenter))|Qt::TextSingleLine,
                     fm.elidedText(display,Qt::ElideMiddle,labelWidth,Qt::TextSingleLine));
    if(badgeWidth){
        const int height=qMax(18,bm.height()+6);
        const QRect badge=mapped(QRect(card.right()-pad-badgeWidth+1,card.center().y()-height/2,badgeWidth,height));
        painter.fillRect(badge,palette.color(QPalette::Highlight));
        painter.setFont(badgeFont);painter.setPen(palette.color(QPalette::HighlightedText));
        painter.drawText(badge,Qt::AlignCenter|Qt::TextSingleLine,count);
    }
    painter.end();
    // Qt consumes device-independent hotspot coordinates, independently
    // of the allocated physical pixmap. Pointer remains outside the card.
    return {std::move(pixmap),QPoint(4,4)};
}
inline void apply(QDrag&drag,const QAbstractItemView&view,const Item&item,qsizetype itemCount) {
    const int requested=qMax(view.iconSize().width(),view.iconSize().height());
    auto visual=render(item,view.palette(),view.font(),requested,view.devicePixelRatioF(),itemCount,view.layoutDirection());
    drag.setPixmap(visual.pixmap);drag.setHotSpot(visual.hotspot);
}
} // namespace MyfmDragAppearance
