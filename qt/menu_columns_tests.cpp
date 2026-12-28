// Derived from MyFM/MyTed menu layout (MIT); see include/smallthingz/LICENSE-myted.
#include <smallthingz/sharp_style.hpp>
#include "../native/applications/myfm/sharp_style.hpp"

#define CHECK(x) do { if (!(x)) qFatal("%s:%d: %s", __FILE__, __LINE__, #x); } while (false)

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
    const int expected=kind==Keys::ExplicitTab?fm.horizontalAdvance(explicitKeys):
        kind==Keys::Visible||(kind==Keys::Hidden&&admission==MenuShortcutAdmission::All)
            ?fm.horizontalAdvance(longKeys.toString(QKeySequence::NativeText)):0;
    CHECK(measured.keys==expected);
    CHECK(painted.keys==(keysAdmitted?expected:0));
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
    CHECK(columns.keys==QFontMetrics(menu.font(),&menu).horizontalAdvance(menuItemKeys(option.text)));
    menu.close();host.close();
    QApplication::processEvents();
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
    app.setStyle(new ::SharpMenuStyle(QStyleFactory::create("Fusion")));
    for(const auto direction:{Qt::LeftToRight,Qt::RightToLeft}) {
        // FM uses exclusively context/direct popup semantics by construction
        // and need not opt into the common-style marker.
        CHECK(verifyDirectPopup(Keys::None,false,true,direction)==
              verifyDirectPopup(Keys::Hidden,false,true,direction));
        verifyDirectPopup(Keys::Visible,false,true,direction);
        verifyDirectPopup(Keys::ExplicitTab,false,true,direction);
    }
    qInfo("SMALLTHINGZ_QT_SHARED_MENU_COLUMNS_PASS");
}
