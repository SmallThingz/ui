// Derived from myted (MIT). See LICENSE-myted.
#pragma once
#include <QtWidgets>
#include "surface_palette.hpp"
#include "tooltip.hpp"
#include "scroll_style.hpp"
#include <cmath>

// Match MyFM sharp menus while retaining the active platform style for
// controls except buttons and the opted-in tabs and scrollbars.
// QMenu and QScrollBar still own navigation, actions and input dispatch.
namespace smallthingz {
namespace detail {
enum class MenuShortcutAdmission { All, Context };

struct MenuColumns {
    int arrows=0, keys=0, nativeKeys=0;
    bool compactReservationSafe=false;
};

// Qt still owns the actual QAction shortcut and its accessible metadata.
// Only canonical native key text is condensed; explicit tab labels that
// are not a recognized key sequence remain exactly as supplied.
inline QString menuItemKeys(const QString &text)
{
    const auto tab=text.indexOf(QLatin1Char('\t'));
    return tab<0?QString():text.mid(tab+1);
}

inline QString compactMenuKey(Qt::Key key,const QString &native,const QFontMetrics &fm)
{
    QChar glyph;
    QString fallback=native;
    switch(key) {
    case Qt::Key_Return: glyph=QChar(0x21b5); if(native==QStringLiteral("Return"))fallback=QStringLiteral("Ret"); break;
    case Qt::Key_Tab: glyph=QChar(0x21b9); break;
    case Qt::Key_Backtab: glyph=QChar(0x21e4); break;
    case Qt::Key_Backspace: glyph=QChar(0x232b); if(native==QStringLiteral("Backspace"))fallback=QStringLiteral("Bksp"); break;
    case Qt::Key_Delete: glyph=QChar(0x2326); if(native==QStringLiteral("Delete"))fallback=QStringLiteral("Del"); break;
    case Qt::Key_Left: glyph=QChar(0x2190); break;
    case Qt::Key_Up: glyph=QChar(0x2191); break;
    case Qt::Key_Right: glyph=QChar(0x2192); break;
    case Qt::Key_Down: glyph=QChar(0x2193); break;
    case Qt::Key_Space: glyph=QChar(0x2423); break;
    // Enter is a different key from Return, including a keypad modifier;
    // keep its native name rather than making the two previews identical.
    case Qt::Key_Escape: if(native==QStringLiteral("Escape"))fallback=QStringLiteral("Esc"); break;
    case Qt::Key_PageUp: if(native==QStringLiteral("Page Up"))fallback=QStringLiteral("PgUp"); break;
    case Qt::Key_PageDown: if(native==QStringLiteral("Page Down"))fallback=QStringLiteral("PgDn"); break;
    case Qt::Key_Insert: if(native==QStringLiteral("Insert"))fallback=QStringLiteral("Ins"); break;
    default: break;
    }
    if(!glyph.isNull()&&fm.inFontUcs4(glyph.unicode()))return QString(glyph);
    return fallback;
}

inline QString compactMenuShortcut(const QString &raw,const QFontMetrics &fm)
{
    if(raw.isEmpty())return raw;
    const auto seq=QKeySequence::fromString(raw,QKeySequence::NativeText);
    if(seq.isEmpty()||seq.toString(QKeySequence::NativeText)!=raw)return raw;
    QStringList actual,compact;
    for(int i=0;i<seq.count();++i) {
        const auto chord=seq[i];
        const auto full=QKeySequence(chord).toString(QKeySequence::NativeText);
        const auto native=QKeySequence(QKeyCombination(Qt::NoModifier,chord.key())).toString(QKeySequence::NativeText);
        actual.append(full);
        // Keep the native modifier order, names and separators intact.
        // When the platform formats a key in another way, leave it alone.
        if(native.isEmpty()||!full.endsWith(native))compact.append(full);
        else compact.append(full.left(full.size()-native.size())+compactMenuKey(chord.key(),native,fm));
    }
    const QString separator=QStringLiteral(", ");
    if(actual.join(separator)!=raw)return raw;
    const QString shown=compact.join(separator);
    return fm.horizontalAdvance(shown)<=fm.horizontalAdvance(raw)?shown:raw;
}

inline QMargins menuShortcutInkMargins(const QString &shown,const QFontMetricsF &fm)
{
    // Reserve both ink bearings independently. Left alignment (RTL) can
    // expose a negative leading bearing, and right alignment (LTR) can
    // expose trailing ink beyond the advance.
    const auto ink=fm.boundingRect(shown);
    const auto advance=fm.horizontalAdvance(shown);
    return {1+int(std::ceil(qMax(0.,-ink.left()))),0,
            1+int(std::ceil(qMax(0.,ink.right()-advance))),0};
}

inline int menuShortcutPreviewWidth(const QString &shown,const QFontMetrics &fm)
{
    if(shown.isEmpty())return 0;
    const QFontMetricsF exact(fm);
    const auto margins=menuShortcutInkMargins(shown,exact);
    // Never round a fitting fractional advance down. Qt elides against
    // its fractional text layout, not QFontMetrics' integer result.
    return int(std::ceil(exact.horizontalAdvance(shown)))+margins.left()+margins.right();
}

inline QString menuItemShortcutPreview(const QStyleOptionMenuItem &item,const QWidget *widget)
{
    return compactMenuShortcut(menuItemKeys(item.text),QFontMetrics(widget?widget->font():item.font,widget));
}

// Qt adds its final *native* maximum shortcut width after sizing rows.
// Measure the actual compact preview separately. For unmarked menus with
// ambiguous context/menu-bar visibility, don't subtract an unproven native
// reservation. In paint only the actual displayed row needs key space;
// every shortcut still aligns to the same trailing edge.
inline MenuColumns menuColumns(const QStyleOptionMenuItem &item,
                               const QWidget *widget, bool measuring,
                               int arrowWidth, MenuShortcutAdmission admission)
{
    MenuColumns columns;
    const QFontMetrics fm(widget?widget->font():item.font,widget);
    const auto raw=menuItemKeys(item.text);
    columns.nativeKeys=qMax(item.reservedShortcutWidth,fm.horizontalAdvance(raw));
    columns.keys=menuShortcutPreviewWidth(compactMenuShortcut(raw,fm),fm);
    int contextNative=0;
    if(item.menuItemType==QStyleOptionMenuItem::SubMenu)columns.arrows=arrowWidth;
    if(const auto *menu=qobject_cast<const QMenu*>(widget)) {
        for(const auto *action:menu->actions()) {
            if(!action->isVisible()||action->isSeparator())continue;
            if(action->menu())columns.arrows=arrowWidth;
            if(!measuring){if(columns.arrows)break;continue;}
            // A QWidgetAction's widget sets its own geometry, not Qt's
            // shortcut reservation. Ordinary QWidgetActions with no widget
            // are unusual; leave their raw reservation conservative.
            if(const auto *wa=qobject_cast<const QWidgetAction*>(action);wa&&wa->defaultWidget())continue;
            const QString text=action->text();
            const auto tab=text.indexOf(QLatin1Char('\t'));
            const bool visibleInContext=tab>=0||action->isShortcutVisibleInContextMenu();
            const auto keys=tab>=0?text.mid(tab+1):action->shortcut().toString(QKeySequence::NativeText);
            const int nativeWidth=fm.horizontalAdvance(keys);
            if(visibleInContext)contextNative=qMax(contextNative,nativeWidth);
            if(admission==MenuShortcutAdmission::All||visibleInContext) {
                columns.nativeKeys=qMax(columns.nativeKeys,nativeWidth);
                columns.keys=qMax(columns.keys,menuShortcutPreviewWidth(compactMenuShortcut(keys,fm),fm));
            }
        }
    }
    columns.compactReservationSafe=admission==MenuShortcutAdmission::Context||contextNative==columns.nativeKeys;
    return columns;
}

inline int menuShortcutWidthAdjustment(const MenuColumns &columns,const QWidget *widget)
{
    if(!qobject_cast<const QMenu*>(widget))return columns.keys;
    return columns.compactReservationSafe?columns.keys-columns.nativeKeys:0;
}

inline int menuNativeShortcutReservation(const MenuColumns &columns,const QWidget *widget)
{
    return qobject_cast<const QMenu*>(widget)?columns.nativeKeys:0;
}
// QMenu can still lay out a raw native shortcut wider than a constrained
// popup QWidget. Paint within the actual visible horizontal row, instead
// of anchoring shortcuts against an offscreen internal action rectangle.
// Keep the original vertical geometry so scrolling never shifts baselines.
inline QRect menuVisibleItemRect(const QStyleOptionMenuItem &item,const QWidget *widget)
{
    auto row=item.rect;
    if(qobject_cast<const QMenu*>(widget)) {
        row.setLeft(qMax(row.left(),widget->rect().left()+1));
        row.setRight(qMin(row.right(),widget->rect().right()-1));
    }
    return row;
}

inline void paintMenuShortcut(QPainter *p,const QRect &rect,const QString &keys,
                              const QFont &font,const QWidget *widget,bool rtl)
{
    // Protect real ink, not only the nominal advance, at either anchor.
    const QFontMetricsF fm(font,widget);
    const auto inner=rect.marginsRemoved(menuShortcutInkMargins(keys,fm));
    if(inner.isEmpty())return;
    p->setFont(font);
    p->drawText(inner,Qt::AlignAbsolute|(rtl?Qt::AlignLeft:Qt::AlignRight)|Qt::AlignVCenter|Qt::TextSingleLine,
                fm.elidedText(keys,Qt::ElideLeft,inner.width()));
}

inline void paintMenuIcon(QPainter*p,const QIcon&icon,const QRect&r,const QColor&fg,bool enabled,bool checked){
  if(icon.isNull()||r.isEmpty())return;
  const auto dpr=p->device()->devicePixelRatioF();
  const auto state=checked?QIcon::On:QIcon::Off;
  const auto mode=enabled?QIcon::Normal:QIcon::Disabled;
  // QPixmapCache is globally bounded. The image depends on more than
  // identity/ink: Qt icon engines can choose a different theme asset or
  // disabled image for the current size, palette and platform style.
  const auto key=QStringLiteral("smallthingz-menu-icon/%1/%2/%3/%4/%5/%6/%7/%8/%9")
   .arg(icon.cacheKey()).arg(fg.rgba()).arg(QString::number(dpr,'g',17))
   .arg(r.width()).arg(r.height()).arg(int(mode)).arg(int(state))
   .arg(qApp->palette().cacheKey()).arg(quintptr(qApp->style()),0,16)
   + QChar(0x1f) + QIcon::themeName() + QChar(0x1f) + QIcon::fallbackThemeName()
   + QChar(0x1f) + QIcon::themeSearchPaths().join(QChar(0x1e))
   + QChar(0x1f) + QIcon::fallbackSearchPaths().join(QChar(0x1e));
  QPixmap pix;
  if(!QPixmapCache::find(key,&pix)){
   pix=icon.pixmap(r.size(),dpr,QIcon::Normal,state);
   // The selected icon theme can contain hard-coded dark/light SVG ink.
   // Recolor only monochrome neutral artwork; preserve multicolour and
   // semantic coloured folder assets. Cache this tiny raster by state+DPR.
   const auto im=pix.toImage().convertToFormat(QImage::Format_ARGB32);
   QColor sample;bool neutral=true;
   for(int y=0;y<im.height()&&neutral;++y){
    const auto*line=reinterpret_cast<const QRgb*>(im.constScanLine(y));
    for(int x=0;x<im.width();++x){const QRgb px=line[x];if(qAlpha(px)<96)continue;
     const auto color=QColor::fromRgb(px);
     if(qMax(color.red(),qMax(color.green(),color.blue()))-qMin(color.red(),qMin(color.green(),color.blue()))>32||
        (sample.isValid()&&qMax(qAbs(sample.red()-color.red()),qMax(qAbs(sample.green()-color.green()),qAbs(sample.blue()-color.blue())))>24)){neutral=false;break;}
     sample=color;
    }
   }
   if(neutral&&sample.isValid()){
    QPainter tint(&pix);tint.setCompositionMode(QPainter::CompositionMode_SourceIn);
    tint.fillRect(QRectF(QPointF(),pix.deviceIndependentSize()),fg);
   }
   else if(!enabled)pix=icon.pixmap(r.size(),dpr,QIcon::Disabled,state);
   if(!pix.isNull())QPixmapCache::insert(key,pix);
  }
  if(pix.isNull())return;
  const auto size=pix.deviceIndependentSize();
  p->drawPixmap(QPointF(r.x()+(r.width()-size.width())/2,r.y()+(r.height()-size.height())/2),pix);
 }
} // namespace detail

// Mark menus owned exclusively by an explicit context/direct-popup path,
// before their first layout. Do not mark shared menu-bar menus: Qt displays
// their QAction shortcuts regardless of the context visibility flag. Mark
// each exclusively context-owned nested menu at construction as well.
inline void useContextMenuColumns(QMenu &menu)
{
    menu.setProperty("smallthingzContextMenuColumns",true);
}

namespace detail {
inline MenuShortcutAdmission menuShortcutAdmission(const QWidget *widget)
{
    return widget&&widget->property("smallthingzContextMenuColumns").toBool()
        ?MenuShortcutAdmission::Context:MenuShortcutAdmission::All;
}
} // namespace detail

inline void useSlimBar(QScrollBar *bar) { bar->setProperty("smallthingzSlim", true); }
inline void useSlimBars(QAbstractScrollArea &area, const QString &verticalName,
                        const QString &horizontalName)
{
    area.verticalScrollBar()->setObjectName(verticalName);
    useSlimBar(area.verticalScrollBar());
    area.horizontalScrollBar()->setObjectName(horizontalName);
    useSlimBar(area.horizontalScrollBar());
}
inline void useSlimBars(QAbstractScrollArea &area, const QString &name)
{
    useSlimBars(area, name, name);
}
inline void useFlatTabs(QTabBar *tabs) { tabs->setProperty("smallthingzFlatTabs", true); }

class SharpMenuStyle final:public detail::ScrollStyle<QPalette::Base, true>, public detail::TooltipSurface {
 QColor tooltipColor(const QPalette &p, QPalette::ColorGroup group) const override {
  return ChromePalette::color(p, group, ChromePalette::Region::Chrome);
 }
 static constexpr int pad=7,iconSize=16,iconGap=4,arrowWidth=12,checkWidth=15;
 static QPalette::ColorGroup menuGroup(const QStyleOption &o,const QWidget*w){
  // An individual disabled QAction changes its option palette, not the menu surface.
  return w?w->palette().currentColorGroup():o.palette.currentColorGroup();
 }
 static QColor menuSurface(const QStyleOption &o,const QWidget*w){
  // Popup menus can inherit a local chrome Window role; always start from
  // native application colors to avoid accumulating tints through submenus.
  return smallthingz::ChromePalette::color(qApp->palette(),menuGroup(o,w),smallthingz::ChromePalette::Region::Chrome);
 }
 static void menuFrame(const QStyleOption &o,QPainter *p,const QWidget*w){
  const auto group=menuGroup(o,w);
  const auto edge=ChromePalette::nativeRolePalette?o.palette.color(group,QPalette::Mid):ChromePalette::mix(menuSurface(o,w),o.palette.color(group,QPalette::WindowText),.13);
  p->save();p->setPen(edge);p->setBrush(Qt::NoBrush);p->drawRect(o.rect.adjusted(0,0,-1,-1));p->restore();
 }
 static bool menu(const QStyleOption*o,const QWidget*w){return qobject_cast<const QMenu*>(w)||qstyleoption_cast<const QStyleOptionMenuItem*>(o);}
 static int checkSpace(const QStyleOptionMenuItem&m){return m.menuHasCheckableItems?checkWidth:0;}
 static int iconSpace(const QStyleOptionMenuItem&m){return m.maxIconWidth>0||!m.icon.isNull()?iconSize+iconGap:0;}
 static QString label(const QStyleOptionMenuItem&m){return m.text.section('\t',0,0);}
 static QString shortcut(const QStyleOptionMenuItem&m,const QWidget*w){return detail::menuItemShortcutPreview(m,w);}
 static QFont itemFont(const QStyleOptionMenuItem&m){auto f=m.font;if(m.menuItemType==QStyleOptionMenuItem::DefaultItem)f.setBold(true);return f;}
 static QFont keysFont(const QStyleOptionMenuItem&m,const QWidget*w){return w?w->font():m.font;}
 static detail::MenuColumns columns(const QStyleOptionMenuItem&m,const QWidget*w,bool measure){
  return detail::menuColumns(m,w,measure,arrowWidth,detail::menuShortcutAdmission(w));
 }
 static constexpr int keyGap=12;
 static bool flatTab(const QWidget *w){
  return qobject_cast<const QTabBar*>(w) && w->property("smallthingzFlatTabs").toBool();
 }
 static void tabShape(const QStyleOptionTab&t,QPainter*p){
  const auto group=t.palette.currentColorGroup();const bool selected=t.state&State_Selected,hover=t.state&State_MouseOver;
  const auto chrome=t.palette.color(group,QPalette::Window),accent=t.palette.color(group,QPalette::Highlight);
  const auto bg=selected?t.palette.color(group,QPalette::Base):hover?smallthingz::ChromePalette::mix(chrome,accent,.12):chrome;
  p->fillRect(t.rect,bg);
  if(selected&&t.rect.height()>0)p->fillRect(QRect(t.rect.left(),t.rect.bottom()-qMin(2,t.rect.height())+1,t.rect.width(),qMin(2,t.rect.height())),accent);
 }
 static void buttonFace(const QStyleOption &b,QPainter *p,bool flat,bool primary){
  const bool down=b.state&(State_Sunken|State_On), enabled=b.state&State_Enabled;
  const bool hover=enabled&&(b.state&State_MouseOver);
  const auto ink=b.palette.windowText().color(), page=b.palette.base().color();
  if(ChromePalette::nativeRolePalette){
   const auto group=b.palette.currentColorGroup();
   const auto fg=b.palette.color(group,primary?QPalette::HighlightedText:QPalette::ButtonText);
   if(primary&&enabled)p->fillRect(b.rect,b.palette.color(group,QPalette::Highlight));
   else if(!flat||hover||down)p->fillRect(b.rect,b.palette.color(group,QPalette::Button));
   if((primary&&enabled&&(hover||down))||((b.state&State_HasFocus)&&(b.state&State_KeyboardFocusChange))){
    p->save();p->setPen(fg);p->setBrush(Qt::NoBrush);
    p->drawRect(b.rect.adjusted(down?3:2,down?3:2,down?-4:-3,down?-4:-3));p->restore();
   }
   return;
  }
  if(primary&&enabled)p->fillRect(b.rect,ChromePalette::mix(ink,page,down?.32:hover?.16:0));
  else if(!flat||hover||down){
   auto fill=ink;
   fill.setAlpha(enabled?(down?55:hover?35:19):10);
   p->fillRect(b.rect,fill);
  }
  if((b.state&State_HasFocus)&&(b.state&State_KeyboardFocusChange)){
   p->save();p->setPen(primary?page:ink);p->drawRect(b.rect.adjusted(2,2,-3,-3));p->restore();
  }
 }
public:
 using ScrollStyle::ScrollStyle;
 int pixelMetric(PixelMetric metric,const QStyleOption*o=nullptr,const QWidget*w=nullptr)const override{
  if(menu(o,w)){if(metric==PM_MenuPanelWidth)return 1;if(metric==PM_MenuHMargin||metric==PM_MenuVMargin)return 0;if(metric==PM_SmallIconSize)return iconSize;}
  return ScrollStyle::pixelMetric(metric,o,w);
 }
 int styleHint(StyleHint hint,const QStyleOption*o=nullptr,const QWidget*w=nullptr,QStyleHintReturn*ret=nullptr)const override{
  if(menu(o,w)&&hint==SH_Menu_Mask)return 0;
  return QProxyStyle::styleHint(hint,o,w,ret);
 }
 QSize sizeFromContents(ContentsType type,const QStyleOption*o,const QSize&s,const QWidget*w=nullptr)const override{
  if(o&&(type==CT_PushButton||type==CT_ToolButton)){
   const int h=o->fontMetrics.height();
   const bool compact=type==CT_ToolButton||(w&&qobject_cast<const QPushButton*>(w)&&static_cast<const QPushButton*>(w)->text().isEmpty());
   return s+QSize(compact?h*3/4:h*2,h);
  }
  if(type==CT_MenuItem)if(const auto*m=qstyleoption_cast<const QStyleOptionMenuItem*>(o)){
   if(m->menuItemType==QStyleOptionMenuItem::Separator)return QSize(1,7);
   if(m->menuItemType==QStyleOptionMenuItem::Normal||m->menuItemType==QStyleOptionMenuItem::DefaultItem||m->menuItemType==QStyleOptionMenuItem::SubMenu){
    const QFontMetrics fm(itemFont(*m),w);const auto c=columns(*m,w,true);
    const int title=fm.size(Qt::TextSingleLine|Qt::TextShowMnemonic,label(*m)).width()+2;
    int width=2*pad+checkSpace(*m)+iconSpace(*m)+title+(c.keys?keyGap:0)+c.arrows;
    width+=detail::menuShortcutWidthAdjustment(c,w);
    if(w&&w->screen()){
     const int screenWidth=w->screen()->availableGeometry().width()-2*pixelMetric(PM_MenuDesktopFrameWidth,o,w)-2;
     width=qMin(width,qMax(1,qMin(screenWidth,w->maximumWidth()-2)-detail::menuNativeShortcutReservation(c,w)));
    }
    return QSize(qMax(1,width),qMax(24,fm.height()+8));
   }
  }
  return ScrollStyle::sizeFromContents(type,o,s,w);
 }
 void drawPrimitive(PrimitiveElement element,const QStyleOption*o,QPainter*p,const QWidget*w=nullptr)const override{
  if(o&&element==PE_PanelMenuBar){p->fillRect(o->rect,o->palette.window());return;}
  if(o&&menu(o,w)){if(element==PE_PanelMenu){p->fillRect(o->rect,menuSurface(*o,w));menuFrame(*o,p,w);return;}if(element==PE_FrameMenu){menuFrame(*o,p,w);return;}}
  QProxyStyle::drawPrimitive(element,o,p,w);
 }
 void drawComplexControl(ComplexControl control,const QStyleOptionComplex*o,QPainter*p,const QWidget*w=nullptr)const override{
  if(control==CC_ToolButton)if(auto*b=qstyleoption_cast<const QStyleOptionToolButton*>(o)){
   if(b->toolButtonStyle==Qt::ToolButtonIconOnly&&!(b->features&QStyleOptionToolButton::MenuButtonPopup)){
    buttonFace(*b,p,true,false);
    b->icon.paint(p,alignedRect(b->direction,Qt::AlignCenter,b->iconSize,b->rect),Qt::AlignCenter,
                  b->state&State_Enabled?QIcon::Normal:QIcon::Disabled,b->state&State_On?QIcon::On:QIcon::Off);
    return;
   }
  }
  ScrollStyle::drawComplexControl(control,o,p,w);
 }
 void drawControl(ControlElement element,const QStyleOption*o,QPainter*p,const QWidget*w=nullptr)const override{
  if(element==CE_PushButton)if(auto*b=qstyleoption_cast<const QStyleOptionButton*>(o)){
   const bool primary=w&&w->property("smallthingzPrimary").toBool()&&(b->state&State_Enabled);
   buttonFace(*b,p,b->features&QStyleOptionButton::Flat,primary);
   QStyleOptionButton label(*b);
   if(ChromePalette::nativeRolePalette)label.palette.setBrush(QPalette::ButtonText,b->palette.brush(primary?QPalette::HighlightedText:QPalette::ButtonText));
   else label.palette.setBrush(QPalette::ButtonText,primary?b->palette.base():b->palette.windowText());
   QProxyStyle::drawControl(CE_PushButtonLabel,&label,p,w);
   return;
  }
  if(flatTab(w)&&(element==CE_TabBarTab||element==CE_TabBarTabShape))if(auto*t=qstyleoption_cast<const QStyleOptionTab*>(o)){
   // Native Qt keeps tab geometry, drag, scrolling, focus/text and close
   // buttons. The flat shape adds an accent line.
   tabShape(*t,p);if(element==CE_TabBarTab)QProxyStyle::drawControl(CE_TabBarTabLabel,o,p,w);return;
  }
  if(o&&element==CE_MenuBarEmptyArea){p->fillRect(o->rect,o->palette.window());return;}
  if(o&&element==CE_MenuEmptyArea&&menu(o,w)){p->fillRect(o->rect,menuSurface(*o,w));return;}
  if(element!=CE_MenuItem){QProxyStyle::drawControl(element,o,p,w);return;}
  auto*m=qstyleoption_cast<const QStyleOptionMenuItem*>(o);if(!m){QProxyStyle::drawControl(element,o,p,w);return;}
  const auto r=detail::menuVisibleItemRect(*m,w);if(r.isEmpty())return;const bool enabled=m->state&State_Enabled,selected=enabled&&(m->state&State_Selected);
  const auto popupGroup=menuGroup(*m,w);
  const auto group=enabled?popupGroup:QPalette::Disabled;
  const auto surface=menuSurface(*m,w);
  const auto selectedSurface=ChromePalette::nativeRolePalette?m->palette.color(group,QPalette::Highlight):ChromePalette::mix(surface,m->palette.color(group,QPalette::Highlight),.32);
  p->save();p->setClipRect(r,Qt::IntersectClip);p->fillRect(r,selected?selectedSurface:surface);
  if(m->menuItemType==QStyleOptionMenuItem::Separator){auto line=m->palette.color(popupGroup,QPalette::Mid);line.setAlpha(120);p->setPen(line);p->drawLine(r.left()+pad,r.center().y(),r.right()-pad,r.center().y());p->restore();return;}
  if(m->menuItemType!=QStyleOptionMenuItem::Normal&&m->menuItemType!=QStyleOptionMenuItem::DefaultItem&&m->menuItemType!=QStyleOptionMenuItem::SubMenu){p->restore();QProxyStyle::drawControl(element,o,p,w);return;}
  const auto fg=m->palette.color(group,ChromePalette::nativeRolePalette&&selected?QPalette::HighlightedText:QPalette::WindowText);
  const auto vr=[&](QRect a){return visualRect(m->direction,r,a);};
  const int check=checkSpace(*m),icons=iconSpace(*m),cy=r.center().y(),left=r.left()+pad;
  if(m->checkType!=QStyleOptionMenuItem::NotCheckable){
   QRect box=vr(QRect(left,cy-5,11,11));p->setPen(fg);p->setBrush(Qt::NoBrush);p->drawRect(box.adjusted(0,0,-1,-1));
   if(m->checked){if(m->checkType==QStyleOptionMenuItem::Exclusive)p->fillRect(box.adjusted(3,3,-3,-3),fg);
    else{QPen pen(fg,1.5,Qt::SolidLine,Qt::SquareCap);p->setPen(pen);p->drawLine(box.left()+2,box.top()+5,box.left()+4,box.top()+7);p->drawLine(box.left()+4,box.top()+7,box.right()-1,box.top()+2);}}
  }
  if(!m->icon.isNull()){auto ir=vr(QRect(left+check,cy-iconSize/2,iconSize,iconSize));detail::paintMenuIcon(p,m->icon,ir,fg,enabled,m->checked);}
  const auto f=itemFont(*m);p->setFont(f);p->setPen(fg);
  const auto keys=shortcut(*m,w);const auto c=columns(*m,w,false);
  const int right=r.right()-pad-c.arrows,leading=left+check+icons;
  const int available=qMax(0,right-leading+1);
  const int keyWidth=keys.isEmpty()?0:qMin(c.keys,qMax(0,available-keyGap-20));
  const int titleRoom=qMax(0,available-(keyWidth?keyWidth+keyGap:0));
  const auto titleRect=vr(QRect(leading,r.top(),titleRoom,r.height()));
  const int mnemonic=styleHint(SH_UnderlineShortcut,m,w)?Qt::TextShowMnemonic:Qt::TextHideMnemonic;
  const QFontMetrics fm(f,w);const bool rtl=m->direction==Qt::RightToLeft;
  p->drawText(titleRect,int(Qt::AlignAbsolute|(rtl?Qt::AlignRight:Qt::AlignLeft)|Qt::AlignVCenter|Qt::TextSingleLine)|mnemonic,
    fm.elidedText(label(*m),Qt::ElideRight,titleRoom,mnemonic));
  if(keyWidth)detail::paintMenuShortcut(p,vr(QRect(right-keyWidth+1,r.top(),keyWidth,r.height())),keys,keysFont(*m,w),w,rtl);
  if(m->menuItemType==QStyleOptionMenuItem::SubMenu){const auto a=vr(QRect(r.right()-pad-arrowWidth+1,cy-4,arrowWidth,8));const int sign=m->direction==Qt::RightToLeft?-1:1;const int x=a.center().x();p->setPen(QPen(fg,1.2));p->drawLine(x-2*sign,cy-4,x+2*sign,cy);p->drawLine(x+2*sign,cy,x-2*sign,cy+4);}
  p->restore();
 }
};


class WindowMenuBar : public QMenuBar {
protected:
    void mousePressEvent(QMouseEvent *e) override {
        if (e->button() == Qt::LeftButton && !actionAt(e->position().toPoint())) {
            if (window()->windowHandle())
                window()->windowHandle()->startSystemMove();
            return;
        }
        QMenuBar::mousePressEvent(e);
    }
    void mouseDoubleClickEvent(QMouseEvent *e) override {
        if (!actionAt(e->position().toPoint())) {
            if (window()->isMaximized())
                window()->showNormal();
            else
                window()->showMaximized();
        } else
            QMenuBar::mouseDoubleClickEvent(e);
    }
};
} // namespace smallthingz
