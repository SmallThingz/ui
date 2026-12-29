// Derived from MyFM/MyTed menu layout (MIT); see include/smallthingz/LICENSE-myted.
#include <smallthingz/sharp_style.hpp>
#include "../native/applications/myfm/sharp_style.hpp"

#define CHECK(x) do { if (!(x)) { fprintf(stderr,"%s:%d: %s\n", __FILE__, __LINE__, #x); std::abort(); } } while (false)

// Test-only access to Qt's real style option for a presented action. No
// production dependency on Qt's protected/private menu implementation.
class MenuOptionProbe final:public QMenu {
public:
    using QMenu::QMenu;
    QStyleOptionMenuItem actualOption(const QAction *action) const {
        QStyleOptionMenuItem option;
        initStyleOption(&option,action);
        return option;
    }
};

enum class Keys { None, Hidden, Visible, ExplicitTab, Invisible };

static const QKeySequence longKeys(QStringLiteral("Ctrl+Alt+Shift+K, Ctrl+Alt+Shift+L"));
static const QString longest=QStringLiteral("Open selected file");
static const QString explicitKeys=QStringLiteral("Ctrl+Shift+F");

static int verifyDirectPopup(Keys kind, bool marked, bool fmProfile,
                             Qt::LayoutDirection direction=Qt::LeftToRight,
                             int maximumWidth=QWIDGETSIZE_MAX)
{
    MenuOptionProbe menu;
    if(marked)smallthingz::useContextMenuColumns(menu);
    menu.setLayoutDirection(direction);
    menu.setMaximumWidth(maximumWidth);
    auto *first=menu.addAction(longest);
    menu.setDefaultAction(first);
    auto *late=menu.addAction(kind==Keys::ExplicitTab?
                              QStringLiteral("Later\t")+explicitKeys:QStringLiteral("Later"));
    if(kind!=Keys::None) {
        late->setShortcut(longKeys);
        late->setShortcutVisibleInContextMenu(kind==Keys::Visible||kind==Keys::Invisible);
    }
    if(kind==Keys::Invisible)late->setVisible(false);
    auto *sub=menu.addMenu(QStringLiteral("Submenu"));
    sub->addAction("Child");

    menu.popup(QPoint(20,20));
    QApplication::processEvents();
    CHECK(menu.isVisible());
    const auto firstOption=menu.actualOption(first);
    const auto lateOption=menu.actualOption(late);
    CHECK(firstOption.menuItemType==QStyleOptionMenuItem::DefaultItem);
    CHECK(!menu.actionGeometry(first).isEmpty());
    CHECK(!menu.actionGeometry(sub->menuAction()).isEmpty());

    using namespace smallthingz::detail;
    const auto admission=fmProfile?MenuShortcutAdmission::Context:menuShortcutAdmission(&menu);
    const auto measured=menuColumns(firstOption,&menu,true,12,admission);
    const auto painted=menuColumns(firstOption,&menu,false,12,admission);
    const bool keysAdmitted=kind==Keys::Visible||kind==Keys::ExplicitTab;
    const auto actualLateKeys=menuItemKeys(lateOption.text);
    if(kind!=Keys::Invisible)
        CHECK(actualLateKeys==(kind==Keys::ExplicitTab?explicitKeys:
            kind==Keys::Visible?longKeys.toString(QKeySequence::NativeText):QString()));
    const QFontMetrics fm(menu.font(),&menu);
    const int expected=kind==Keys::ExplicitTab?menuShortcutPreviewWidth(compactMenuShortcut(explicitKeys,fm),fm):
        kind==Keys::Visible||(kind==Keys::Hidden&&admission==MenuShortcutAdmission::All)
            ?menuShortcutPreviewWidth(compactMenuShortcut(longKeys.toString(QKeySequence::NativeText),fm),fm):0;
    CHECK(measured.keys==expected);
    // Paint reserves just the actual row; this first row has no shortcut.
    CHECK(painted.keys==0);
    const auto paintedLate=menuColumns(lateOption,&menu,false,12,admission);
    if(kind!=Keys::Invisible)CHECK(paintedLate.keys==(keysAdmitted?expected:0));
    CHECK(measured.arrows==12&&painted.arrows==12);
    CHECK(menu.sizeHint().width()>0);
    const int width=menu.actionGeometry(first).width();
    if(maximumWidth==QWIDGETSIZE_MAX) {
        auto titleFont=firstOption.font;
        titleFont.setBold(true);
        if(fmProfile) {
            if(titleFont.pointSizeF()>0)titleFont.setPointSizeF(titleFont.pointSizeF()*1.08);
            else if(titleFont.pixelSize()>0)titleFont.setPixelSize(qCeil(titleFont.pixelSize()*1.08));
        }
        const QFontMetrics title(titleFont,&menu);
        const int minimum=title.size(Qt::TextSingleLine|Qt::TextShowMnemonic,longest).width()+14+12+
                          (keysAdmitted?expected+12:0);
        if(width<minimum)
            qFatal("menu width %d < %d (screen %d, admitted keys %d, FM %d)",
                   width,minimum,menu.screen()->availableGeometry().width(),expected,fmProfile);
    }
    const QPixmap rendered=menu.grab();
    CHECK(!rendered.isNull()&&rendered.deviceIndependentSize().width()==menu.width());
    menu.close();
    QApplication::processEvents();
    return width;
}

static void verifyMenuBar()
{
    QWidget host;
    QMenuBar bar(&host);
    MenuOptionProbe menu(QStringLiteral("File"),&bar);
    auto *action=menu.addAction(QStringLiteral("Open"));
    action->setShortcut(longKeys);
    action->setShortcutVisibleInContextMenu(false);
    bar.addMenu(&menu);
    host.resize(500,120);
    bar.resize(500,bar.sizeHint().height());
    host.show();bar.show();
    QApplication::processEvents();
    const auto position=bar.actionGeometry(menu.menuAction()).center();
    CHECK(bar.actionGeometry(menu.menuAction()).contains(position));
    // Exercise QMenuBar's native activation path, not QMenu::popup directly.
    QMouseEvent event(QEvent::MouseButtonPress,QPointF(position),
        QPointF(bar.mapToGlobal(position)),Qt::LeftButton,Qt::LeftButton,Qt::NoModifier);
    QApplication::sendEvent(&bar,&event);
    QApplication::processEvents();
    CHECK(menu.isVisible());
    const auto option=menu.actualOption(action);
    using namespace smallthingz::detail;
    CHECK(menuShortcutAdmission(&menu)==MenuShortcutAdmission::All);
    CHECK(menuItemKeys(option.text)==longKeys.toString(QKeySequence::NativeText));
    const auto columns=menuColumns(option,&menu,true,12,menuShortcutAdmission(&menu));
    const QFontMetrics fm(menu.font(),&menu);
    CHECK(columns.keys==menuShortcutPreviewWidth(compactMenuShortcut(menuItemKeys(option.text),fm),fm));
    menu.close();host.close();
    QApplication::processEvents();
}

class ShortcutTranslator final : public QTranslator {
public:
    QString translate(const char *context,const char *source,const char *,int) const override {
        if(QByteArray(context)=="QShortcut"&&QByteArray(source)=="Ctrl")return QStringLiteral("Strg");
        if(QByteArray(context)=="QShortcut"&&QByteArray(source)=="Return")return QStringLiteral("Eingabe");
        return {};
    }
};

static void verifyCompactShortcuts(const char *profile)
{
    using namespace smallthingz::detail;
    const QFont font(QStringLiteral("DejaVu Sans"),12);
    const QFontMetrics fm(font);
    const QKeySequence properties(QKeyCombination(Qt::ControlModifier,Qt::Key_Return));
    const QKeySequence keypad(QKeyCombination(Qt::ControlModifier|Qt::KeypadModifier,Qt::Key_Enter));
    const auto raw=properties.toString(QKeySequence::NativeText);
    const auto shown=compactMenuShortcut(raw,fm);
    CHECK(shown!=raw);
    CHECK(compactMenuKey(Qt::Key_Return,QStringLiteral("Return"),fm)==
          (fm.inFontUcs4(0x21b5)?QString(QChar(0x21b5)):QStringLiteral("Ret")));
    CHECK(fm.horizontalAdvance(shown)<fm.horizontalAdvance(raw));
    CHECK(compactMenuShortcut(keypad.toString(QKeySequence::NativeText),fm)!=shown);
    CHECK(compactMenuShortcut(QStringLiteral("Ctrl++"),fm)==QStringLiteral("Ctrl++"));
    CHECK(compactMenuShortcut(QStringLiteral("Owned arbitrary tab label"),fm)==QStringLiteral("Owned arbitrary tab label"));
    const QKeySequence multi(QKeyCombination(Qt::ControlModifier|Qt::AltModifier,Qt::Key_Return),
                             QKeyCombination(Qt::ShiftModifier,Qt::Key_Backspace));
    const auto multiRaw=multi.toString(QKeySequence::NativeText);
    const auto multiShown=compactMenuShortcut(multiRaw,fm);
    CHECK(multiShown.contains(QStringLiteral(", "))&&fm.horizontalAdvance(multiShown)<=fm.horizontalAdvance(multiRaw));
    const auto bindings=multi.toString(QKeySequence::PortableText);
    for(const auto key:{Qt::Key_Escape,Qt::Key_Tab,Qt::Key_Backtab,Qt::Key_Backspace,Qt::Key_Delete,
                         Qt::Key_Left,Qt::Key_Right,Qt::Key_Up,Qt::Key_Down,Qt::Key_PageUp,Qt::Key_PageDown,
                         Qt::Key_Home,Qt::Key_End,Qt::Key_Space,Qt::Key_Insert}) {
        const auto original=QKeySequence(QKeyCombination(Qt::AltModifier,key)).toString(QKeySequence::NativeText);
        const auto preview=compactMenuShortcut(original,fm);
        CHECK(!preview.isEmpty()&&fm.horizontalAdvance(preview)<=fm.horizontalAdvance(original));
    }
    ShortcutTranslator translator;QCoreApplication::installTranslator(&translator);
    const auto localized=properties.toString(QKeySequence::NativeText);
    const auto translated=compactMenuShortcut(localized,fm);
    // Native Qt modifier spelling is preserved, not manually reconstructed.
    const auto mod=QKeySequence(QKeyCombination(Qt::ControlModifier,Qt::Key_A)).toString(QKeySequence::NativeText);
    CHECK(translated.startsWith(mod.left(mod.size()-1)));
    CHECK(fm.horizontalAdvance(translated)<=fm.horizontalAdvance(localized));
    QCoreApplication::removeTranslator(&translator);
    CHECK(properties.toString(QKeySequence::NativeText)==raw);
    CHECK(multi.toString(QKeySequence::PortableText)==bindings);

    for(const auto direction:{Qt::LeftToRight,Qt::RightToLeft}) {
        MenuOptionProbe menu;menu.setFont(font);menu.setLayoutDirection(direction);smallthingz::useContextMenuColumns(menu);
        auto *action=menu.addAction(QStringLiteral("Properties"));action->setShortcut(properties);action->setShortcutVisibleInContextMenu(true);
        auto *other=menu.addAction(QStringLiteral("Very long title to be elided when constrained"));other->setShortcut(multi);other->setShortcutVisibleInContextMenu(true);
        auto *sub=menu.addMenu(QStringLiteral("Submenu"));sub->addAction(QStringLiteral("Child"));
        menu.setMaximumWidth(160);
        menu.popup(QPoint(20,20));QApplication::processEvents();
        CHECK(menu.isVisible());
        auto item=menu.actualOption(action);
        // QMenu::paintEvent fills the actual action rectangle after its
        // protected initStyleOption call; mirror that exact public geometry.
        item.rect=menu.actionGeometry(action);
        const auto preview=menuItemShortcutPreview(item,&menu);
        CHECK(menuItemKeys(item.text)==raw&&action->shortcut()==properties);
        CHECK(preview==shown);
        const auto rawRow=menu.actionGeometry(action);
        const auto row=menuVisibleItemRect(item,&menu);
        CHECK(row.height()==rawRow.height()&&row.y()==rawRow.y());
        const auto cols=menuColumns(item,&menu,false,12,MenuShortcutAdmission::Context);
        const int available=row.width()-14-cols.arrows-(item.menuHasCheckableItems?15:0)-(item.maxIconWidth>0?20:0);
        // The actual row has enough width for the compact key preview and
        // minimum title, even where the neighboring long shortcut is elided.
        CHECK(cols.keys==menuShortcutPreviewWidth(shown,fm));
        CHECK(available>=cols.keys+12+20);
        const auto pix=menu.grab();
        CHECK(!pix.isNull()&&pix.deviceIndependentSize().width()==menu.width());
        const qreal dpr=pix.devicePixelRatio();
        CHECK(qFuzzyCompare(dpr,qEnvironmentVariable("QT_SCALE_FACTOR","1").toDouble()));
        const int keyRight=row.right()-7-cols.arrows;
        const auto key=QStyle::visualRect(direction,row,QRect(keyRight-cols.keys+1,row.top(),cols.keys,row.height()));
        const auto image=pix.toImage().convertToFormat(QImage::Format_ARGB32);
        const int left=qRound(key.left()*dpr),right=qRound((key.right()+1)*dpr)-1;
        const int top=qRound(key.top()*dpr),bottom=qRound((key.bottom()+1)*dpr)-1;
        CHECK(image.rect().contains(QPoint(left,top))&&image.rect().contains(QPoint(right,bottom)));
        const auto bg=image.pixel(left,top);
        int ink=0,edgeInk=0;
        for(int yy=top;yy<=bottom;++yy)for(int xx=left;xx<=right;++xx)if(image.pixel(xx,yy)!=bg){
            ++ink;if(xx==left||xx==right)++edgeInk;
        }
        fprintf(stderr,"pixel probe %s %s widget%d rawRow%d visibleRow%d frame %d,%d..%d,%d ink%d edge%d bg%08x\n",profile,direction==Qt::LeftToRight?"ltr":"rtl",menu.width(),rawRow.width(),row.width(),left,top,right,bottom,ink,edgeInk,bg);
        CHECK(pix.save(QStringLiteral("properties-%1-%2.png").arg(QString::fromLatin1(profile),direction==Qt::LeftToRight?QStringLiteral("ltr"):QStringLiteral("rtl"))));
        CHECK(ink>8&&edgeInk==0);
        fprintf(stderr,"%s %s DPR%.1f row%d shortcut %s → %s advance%d ink_width%d ink_pixels%d edge_pixels%d\n",profile,direction==Qt::LeftToRight?"ltr":"rtl",dpr,row.width(),qPrintable(raw),qPrintable(shown),fm.horizontalAdvance(shown),cols.keys,ink,edgeInk);
        CHECK(menu.actualOption(action).text==item.text&&action->shortcut()==properties);
        menu.close();QApplication::processEvents();
    }
}

// Regress fractional metrics rounding: integer QFontMetrics can round
// a 13.078px F2 advance to 13px, where Qt's true layout replaces it by
// an ellipsis even though the menu has ample available space.
static void verifyCompleteShortcutInk(const char *profile)
{
    using namespace smallthingz::detail;
    const QStringList rawKeys={QStringLiteral("F2"),QStringLiteral("F1"),QStringLiteral("Alt+Return"),
        QStringLiteral("Ctrl+Return"),QStringLiteral("Shift+Delete"),QStringLiteral("Delete"),
        QStringLiteral("Ctrl+C"),QStringLiteral("Ctrl+X"),QStringLiteral("Ctrl+Alt+Shift+Delete"),
        QStringLiteral("Alt+Tab"),QStringLiteral("Page Up"),QStringLiteral("Backspace"),
        QStringLiteral("Ctrl+Alt+Return, Shift+Backspace")};
    for(const auto family:{QStringLiteral("Sans Serif"),QStringLiteral("DejaVu Sans"),QStringLiteral("Noto Sans")})
        for(int size=8;size<=18;++size) {
            const QFont font(family,size);const QFontMetrics fm(font);const QFontMetricsF exact(fm);
            for(const auto &raw:rawKeys) {
                const auto key=compactMenuShortcut(raw,fm);
                const auto bearings=menuShortcutInkMargins(key,exact);
                const int width=menuShortcutPreviewWidth(key,fm)-bearings.left()-bearings.right();
                CHECK(width>=exact.horizontalAdvance(key));
                CHECK(bearings.left()>-exact.boundingRect(key).left()&&bearings.right()>exact.boundingRect(key).right()-exact.horizontalAdvance(key));
                CHECK(exact.elidedText(key,Qt::ElideLeft,width)==key);
                CHECK(fm.elidedText(key,Qt::ElideLeft,width)==key);
            }
        }
    for(const auto direction:{Qt::LeftToRight,Qt::RightToLeft})
        for(int size:{9,10,11,12})
        for(int first:{0,7}) {
            // Offscreen Qt at 2x has a shorter logical output. Two real
            // visible menus cover every key without testing scrolled-off rows.
            const auto group=rawKeys.mid(first,7);
            MenuOptionProbe menu;menu.setFont(QFont(QStringLiteral("Sans Serif"),size));
            menu.setLayoutDirection(direction);smallthingz::useContextMenuColumns(menu);
            QList<QAction*> actions;
            for(const auto &raw:group)actions.append(menu.addAction(QStringLiteral("Action\t")+raw));
            menu.popup(QPoint(20,20));QApplication::processEvents();
            menu.setActiveAction(nullptr);QApplication::processEvents();
            const auto pix=menu.grab();const auto image=pix.toImage().convertToFormat(QImage::Format_ARGB32);
            CHECK(!pix.isNull()&&pix.deviceIndependentSize().width()==menu.width());
            const qreal dpr=pix.devicePixelRatio();
            const auto font=menu.font();
            int total=0;
            for(int i=0;i<actions.size();++i) {
                auto item=menu.actualOption(actions[i]);item.rect=menu.actionGeometry(actions[i]);
                CHECK(menuItemKeys(item.text)==group[i]);
                CHECK(actions[i]->text()==QStringLiteral("Action\t")+group[i]);
                const auto row=menuVisibleItemRect(item,&menu);
                const auto cols=menuColumns(item,&menu,false,12,MenuShortcutAdmission::Context);
                const auto shown=menuItemShortcutPreview(item,&menu);
                CHECK(row.width()>=cols.keys+14+12+20);
                const int keyRight=row.right()-7-cols.arrows;
                const auto key=QStyle::visualRect(direction,row,QRect(keyRight-cols.keys+1,row.top(),cols.keys,row.height()));
                const int l=qRound(key.left()*dpr),r=qRound((key.right()+1)*dpr)-1;
                const int t=qRound(key.top()*dpr),b=qRound((key.bottom()+1)*dpr)-1;
                CHECK(image.rect().contains(QPoint(l,t))&&image.rect().contains(QPoint(r,b)));
                const auto bg=image.pixel(l,t);
                QPixmap reference(pix.size());reference.setDevicePixelRatio(dpr);reference.fill(QColor::fromRgba(bg));
                { QPainter p(&reference);p.setFont(font);p.setPen(item.palette.color(menu.palette().currentColorGroup(),QPalette::WindowText));
                  const QFontMetricsF m(font,&menu);const auto ink=m.boundingRect(shown);
                  const auto refKey=key.adjusted(1+int(std::ceil(qMax(0.,-ink.left()))),0,-1-int(std::ceil(qMax(0.,ink.right()-m.horizontalAdvance(shown)))),0);
                  p.drawText(refKey,Qt::AlignAbsolute|(direction==Qt::RightToLeft?Qt::AlignLeft:Qt::AlignRight)|Qt::AlignVCenter|Qt::TextSingleLine,shown); }
                const auto expected=reference.toImage().convertToFormat(QImage::Format_ARGB32);
                int ink=0,mismatch=0,edge=0;
                for(int y=t;y<=b;++y)for(int x=l;x<=r;++x) {
                    const bool actual=image.pixel(x,y)!=bg,wanted=expected.pixel(x,y)!=bg;
                    ink+=actual;mismatch+=actual!=wanted;edge+=actual&&(x==l||x==r);
                }
                if(!ink||mismatch||edge)fprintf(stderr,"%s font%d %s DPR%.1f raw=%s expected=%s advance=%.3f width%d ink%d mismatch%d edge%d\n",profile,size,direction==Qt::RightToLeft?"rtl":"ltr",dpr,qPrintable(group[i]),qPrintable(shown),QFontMetricsF(font,&menu).horizontalAdvance(shown),cols.keys,ink,mismatch,edge);
                CHECK(ink>4&&mismatch==0&&edge==0);
                total+=ink;
            }
            CHECK(pix.save(QStringLiteral("all-shortcuts-%1-%2-%3-%4.png").arg(QString::fromLatin1(profile),direction==Qt::LeftToRight?QStringLiteral("ltr"):QStringLiteral("rtl")).arg(size).arg(first)));
            fprintf(stderr,"ALL_SHORTCUT_INK %s %s DPR%.1f font%d keys%lld ink%d exact match\n",profile,direction==Qt::LeftToRight?"ltr":"rtl",dpr,size,static_cast<long long>(actions.size()),total);
            menu.close();QApplication::processEvents();
        }
}

int main(int argc,char **argv)
{
    QApplication app(argc,argv);
    app.setStyle(new smallthingz::SharpMenuStyle(QStyleFactory::create("Fusion")));
    for(const auto direction:{Qt::LeftToRight,Qt::RightToLeft}) {
        const int noKeys=verifyDirectPopup(Keys::None,true,false,direction);
        const int hidden=verifyDirectPopup(Keys::Hidden,true,false,direction);
        const int legacy=verifyDirectPopup(Keys::Hidden,false,false,direction);
        const int shown=verifyDirectPopup(Keys::Visible,true,false,direction);
        const int explicitTab=verifyDirectPopup(Keys::ExplicitTab,true,false,direction);
        CHECK(noKeys==hidden);
        CHECK(legacy>hidden);
        CHECK(shown>hidden&&explicitTab>hidden);
        // QMenu omits invisible actions entirely; helper must do the same.
        verifyDirectPopup(Keys::Invisible,true,false,direction);
        verifyDirectPopup(Keys::Visible,true,false,direction,280);
    }
    verifyMenuBar();
    verifyCompactShortcuts("shared");
    verifyCompleteShortcutInk("shared");
    app.setStyle(new ::SharpMenuStyle(QStyleFactory::create("Fusion")));
    for(const auto direction:{Qt::LeftToRight,Qt::RightToLeft}) {
        // FM uses exclusively context/direct popup semantics by construction
        // and need not opt into the common-style marker.
        CHECK(verifyDirectPopup(Keys::None,false,true,direction)==
              verifyDirectPopup(Keys::Hidden,false,true,direction));
        verifyDirectPopup(Keys::Visible,false,true,direction);
        verifyDirectPopup(Keys::ExplicitTab,false,true,direction);
    }
    verifyCompactShortcuts("myfm");
    verifyCompleteShortcutInk("myfm");
    fprintf(stderr,"SMALLTHINGZ_QT_SHARED_MENU_COLUMNS_PASS\n");
    qInfo("SMALLTHINGZ_QT_SHARED_MENU_COLUMNS_PASS");
}
