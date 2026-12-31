#include <QMainWindow>
#include <smallthingz/chrome.hpp>
#include <smallthingz/chrome_metrics.hpp>
#include <smallthingz/desktop_ui.hpp>
#include <QKeyEvent>
#include <QStandardItemModel>
#include <QIconEngine>
#include <QImage>
#include <QDir>
#include <smallthingz/overview.hpp>
#include <smallthingz/widgets.hpp>
#include <QFormLayout>
#include <QProxyStyle>
#include <QApplication>
#include <QListWidget>
#include <QPainter>
#include <QStyleOption>

#define CHECK(condition) do { if (!(condition)) qFatal("Failed: " #condition); } while (false)

namespace {
class ModeProbe final : public QIconEngine {
    QIcon::Mode *mode_;
public:
    explicit ModeProbe(QIcon::Mode *mode):mode_(mode){}
    QIconEngine *clone() const override {return new ModeProbe(mode_);}
    void paint(QPainter *p,const QRect &rect,QIcon::Mode mode,QIcon::State) override {
        *mode_=mode;p->fillRect(rect,mode==QIcon::Disabled?QColor(90,100,110):QColor(220,230,240));
    }
    QPixmap pixmap(const QSize &size,QIcon::Mode mode,QIcon::State state) override {
        QPixmap image(size);image.fill(Qt::transparent);QPainter painter(&image);
        paint(&painter,image.rect(),mode,state);return image;
    }
};

void verifySharedDesktopMetricRoles()
{
    using namespace smallthingz;
    QWidget host;
    auto font=host.font();
    const int original=qMax(12,host.fontMetrics().height());
    auto toolbar=new IconButton("Find","view-grid",QStyle::SP_FileDialogListView,IconButton::MetricRole::Toolbar,&host);
    auto inlineAction=new IconButton("Find","view-grid",QStyle::SP_FileDialogListView,&host);
    CHECK(toolbar->focusPolicy()==Qt::StrongFocus);
    int activated=0;
    QObject::connect(toolbar,&QToolButton::clicked,&host,[&]{++activated;});
    for(int percent:{100,150,200}) {
        font.setPixelSize(original*percent/100);
        host.setFont(font);
        const auto metric=chromeMetricsFor(*toolbar);
        CHECK(toolbar->metricRole()==IconButton::MetricRole::Toolbar);
        CHECK(toolbar->iconSize()==QSize(metric.toolbarIcon,metric.toolbarIcon));
        CHECK(toolbar->sizeHint()==QSize(metric.toolbarHeight,metric.toolbarHeight));
        CHECK(toolbar->minimumSizeHint()==QSize(metric.toolbarHeight,metric.toolbarHeight));
        CHECK(inlineAction->iconSize().width()==qMax(inlineAction->fontMetrics().height(),
            inlineAction->style()->pixelMetric(QStyle::PM_SmallIconSize,nullptr,inlineAction)));
        toolbar->resize(toolbar->sizeHint());
        toolbar->show();
        host.show();
        QApplication::processEvents();
        CHECK(!toolbar->grab().isNull());
        // The common symbol should stay centered/no clipping on physical DPR
        // without the layout multiplying a logical icon size.
        for(qreal dpr:{1.0,1.5,2.0}) {
            const auto pixmap=toolbar->icon().pixmap(toolbar->iconSize(),dpr,QIcon::Normal);
            const auto image=pixmap.toImage().convertToFormat(QImage::Format_ARGB32);
            CHECK(!image.isNull() && image.width()==image.height());
            CHECK(qAbs(pixmap.devicePixelRatio()-dpr)<=.01);
            CHECK(qAbs(image.width()-qRound(toolbar->iconSize().width()*dpr))<=1);
            QRect opaque;
            for(int y=0;y<image.height();++y)for(int x=0;x<image.width();++x)
                if(qAlpha(image.pixel(x,y))>32)opaque=opaque.united(QRect(x,y,1,1));
            CHECK(!opaque.isEmpty() && opaque.width()>=image.width()/2);
            CHECK(opaque.left()>0 && opaque.top()>0 && opaque.right()<image.width()-1 && opaque.bottom()<image.height()-1);
            CHECK(qAbs(opaque.center().x()-image.rect().center().x())<=2);
            CHECK(qAbs(opaque.center().y()-image.rect().center().y())<=2);
        }
    }
    QApplication::setActiveWindow(&host);
    toolbar->setFocus(Qt::TabFocusReason);
    QKeyEvent press(QEvent::KeyPress,Qt::Key_Space,Qt::NoModifier);
    QKeyEvent release(QEvent::KeyRelease,Qt::Key_Space,Qt::NoModifier);
    QApplication::sendEvent(toolbar,&press);QApplication::sendEvent(toolbar,&release);
    CHECK(activated==1);
    // The merged Deck's dynamic symbol binding must not replace a cached
    // engine during an identical status bind, yet a real symbol change works.
    const auto iconKey=toolbar->icon().cacheKey();
    toolbar->setSymbol("view-grid",QStyle::SP_FileDialogListView);
    CHECK(toolbar->icon().cacheKey()==iconKey);
    toolbar->setSymbol("media-playback-start",QStyle::SP_MediaPlay);
    CHECK(toolbar->icon().cacheKey()!=iconKey && !toolbar->icon().isNull());
    const auto playingKey=toolbar->icon().cacheKey();
    toolbar->setSymbol("media-playback-start",QStyle::SP_MediaPlay);
    CHECK(toolbar->icon().cacheKey()==playingKey);
    CHECK(inlineAction->metricRole()==IconButton::MetricRole::Compact);
    CHECK(toolbar->metricRole()==IconButton::MetricRole::Toolbar);
    CHECK(toolbar->focusPolicy()==Qt::StrongFocus);

    // The native toolbar owns QAction and overflow layout. Its icon metric
    // and the standalone command button follow the same effective font.
    QMainWindow window;
    auto *nativeBar=new ChromeToolBar("Commands",&window);
    window.addToolBar(nativeBar);
    auto *action=nativeBar->addAction(systemIcon(*nativeBar,"view-grid",QStyle::SP_FileDialogListView),
                                      "Fixture");
    int iconChanges=0;
    QObject::connect(nativeBar,&QToolBar::iconSizeChanged,&window,[&]{++iconChanges;});
    window.resize(500,300);window.show();
    for(int percent:{100,150,200}) {
        font.setPixelSize(original*percent/100);
        window.setFont(font);
        QApplication::processEvents();
        const int side=chromeMetricsFor(*nativeBar).toolbarIcon;
        CHECK(nativeBar->iconSize()==QSize(side,side));
        auto *nativeButton=qobject_cast<QToolButton*>(nativeBar->widgetForAction(action));
        CHECK(nativeButton && nativeButton->iconSize()==nativeBar->iconSize());
        CHECK(!nativeBar->grab().isNull());
        const int unchanged=iconChanges;
        QEvent duplicateFont(QEvent::FontChange);
        QApplication::sendEvent(nativeBar,&duplicateFont);
        CHECK(iconChanges==unchanged);
    }
    CHECK(iconChanges>0);
    CHECK(nativeBar->actions().contains(action));

    // Shared plain notes are literal, wrapped native text. Shared action
    // ownership and callbacks follow QObject context lifetime.
    QWidget formHost;
    auto *form=new FormRows(formHost);
    const auto formGap=[](const QWidget &w){return qMin(6,qMax(1,(w.fontMetrics().height()+2)/4));};
    CHECK(form->contentsMargins().left()<=qMin(12,2*spacing(formHost)));
    CHECK(form->horizontalSpacing()==formGap(formHost));
    CHECK(form->verticalSpacing()==formGap(formHost));
    auto *note=plainTextNote("<a href='example'>Literal</a>");
    form->addRow(note);
    CHECK(note->text()=="<a href='example'>Literal</a>");
    CHECK(note->wordWrap() && note->textFormat()==Qt::PlainText);
    CHECK(!note->openExternalLinks() && note->textInteractionFlags()==Qt::NoTextInteraction);
    CHECK(note->parentWidget()==&formHost);
    QWidget *lifetime=new QWidget;
    int triggered=0;
    auto *button=textActionButton(*lifetime,"Fixture","view-grid",
        QStyle::SP_FileDialogListView,[&]{++triggered;},&formHost);
    form->addRow(button);
    CHECK(button->parentWidget()==&formHost && !button->icon().isNull());
    button->click();CHECK(triggered==1);
    delete lifetime;button->click();CHECK(triggered==1);
    form->setContentsMargins(3,4,5,6);
    form->setFieldGrowthPolicy(QFormLayout::FieldsStayAtSizeHint);
    formHost.resize(300,210);formHost.show();
    for(int percent:{100,150,200}) {
        font.setPixelSize(original*percent/100);
        formHost.setFont(font);
        QApplication::processEvents();
        CHECK(form->horizontalSpacing()==formGap(formHost));
        CHECK(form->verticalSpacing()==formGap(formHost));
        CHECK(formGap(formHost)<=spacing(formHost)&&formGap(formHost)<2*spacing(formHost));
        CHECK(form->contentsMargins()==QMargins(3,4,5,6));
        CHECK(form->fieldGrowthPolicy()==QFormLayout::FieldsStayAtSizeHint);
        CHECK(button->iconSize().width()==qMax(button->fontMetrics().height(),
            button->style()->pixelMetric(QStyle::PM_SmallIconSize,nullptr,button)));
        formHost.resize(300,qMax(210,form->sizeHint().height()));
        QApplication::processEvents();
        CHECK(note->width()>0&&note->height()>=note->heightForWidth(note->width()));
        CHECK(button->height()>=button->sizeHint().height());
        CHECK(formHost.rect().contains(note->geometry())&&formHost.rect().contains(button->geometry()));
        CHECK(button->text()=="Fixture" && !formHost.grab().isNull());
    }

    // Settings may nest a form under an existing layout. The non-owning
    // metric context must never install a second top-level widget layout.
    QWidget nestedHost;
    auto *outer=new QVBoxLayout(&nestedHost);
    auto *nested=new FormRows(nestedHost,nullptr);
    CHECK(nested->contentsMargins()==QMargins());
    CHECK(nestedHost.layout()==outer);
    outer->addLayout(nested);
    CHECK(nested->parent()==outer && nested->parentWidget()==&nestedHost);
    auto *nestedNote=plainTextNote("Nested fixture");
    nested->addRow(nestedNote);
    nested->setContentsMargins(7,8,9,10);
    nested->setFieldGrowthPolicy(QFormLayout::ExpandingFieldsGrow);
    nestedHost.resize(300,210);nestedHost.show();
    for(int percent:{100,150,200}) {
        font.setPixelSize(original*percent/100);
        nestedHost.setFont(font);
        QApplication::processEvents();
        CHECK(nestedHost.layout()==outer && nested->parent()==outer);
        CHECK(nested->horizontalSpacing()==formGap(nestedHost));
        CHECK(nested->verticalSpacing()==formGap(nestedHost));
        CHECK(formGap(nestedHost)<=spacing(nestedHost)&&formGap(nestedHost)<2*spacing(nestedHost));
        CHECK(nested->contentsMargins()==QMargins(7,8,9,10));
        CHECK(nested->fieldGrowthPolicy()==QFormLayout::ExpandingFieldsGrow);
        nestedHost.resize(300,qMax(210,outer->sizeHint().height()));
        QApplication::processEvents();
        CHECK(nestedNote->width()>0&&nestedNote->height()>=nestedNote->heightForWidth(nestedNote->width()));
        CHECK(nestedHost.rect().contains(nestedNote->geometry()));
        CHECK(!nestedHost.grab().isNull());
    }

    // The shared merged Deck header remains native-sortable and has a
    // continuous palette surface with native labels at enlarged type sizes.
    QTreeWidget table;
    auto *header=new FlatHeader(&table);
    table.setHeader(header);
    table.setColumnCount(2);table.setHeaderLabels({"File","Status"});
    table.setSortingEnabled(true);
    for(int percent:{100,150,200}) {
        font.setPixelSize(original*percent/100);table.setFont(font);
        table.resize(340,200);table.show();
        QApplication::processEvents();
        header->setSortIndicator(1,Qt::DescendingOrder);
        CHECK(header->sortIndicatorSection()==1 && header->sortIndicatorOrder()==Qt::DescendingOrder);
        CHECK(header->height()>=header->fontMetrics().height()+2*spacing(*header));
        CHECK(!header->grab().isNull());
    }

    // Measured compact role budgets at 100/150/200% effective fonts.
    for(int percent:{100,150,200}) {
        font.setPixelSize(original*percent/100);
        host.setFont(font);
        const auto d=compactLayoutMetricsFor(host);
        const auto oldHeight=qMax(44,host.fontMetrics().height()*2+14);
        const auto two=summaryMetricsFor(&host,font,true,true);
        const auto one=summaryMetricsFor(&host,font,false,true);
        CHECK(d.formGap==formGap(host)&&d.formGap<=spacing(host)&&d.formGap<2*spacing(host));
        CHECK(one.height<two.height && one.height>=one.icon);
        CHECK(two.height>=two.titleHeight+two.detailHeight+two.lineGap);
        CHECK(two.height<=oldHeight+qMax(0,two.titleHeight-host.fontMetrics().height()));
        qInfo("compact metrics font=%d old row=%d two=%d single=%d old form gap=%d compact gap=%d target=%d",
              host.fontMetrics().height(),oldHeight,two.height,one.height,2*spacing(host),
              d.formGap,chromeMetricsFor(host).toolbarHeight);
    }

    // Exercise the actual delegate's painted disabled state and scaled icon
    // reservation, not just the arithmetic helper.
    QListWidget list;
    list.setFont(font);
    QStandardItemModel model;
    QIcon::Mode delivered=QIcon::Normal;
    auto *item=new QStandardItem(QIcon(new ModeProbe(&delivered)),"Fixture");
    item->setEnabled(false);
    item->setData("Secondary",SummaryDelegate::Subtitle);
    model.appendRow(item);
    SummaryDelegate delegate;
    QStyleOptionViewItem option;
    option.initFrom(&list);
    option.widget=&list;
    option.font=list.font();
    option.fontMetrics=list.fontMetrics();
    option.state &= ~QStyle::State_Enabled;
    option.rect=QRect(0,0,260,delegate.sizeHint(option,model.index(0,0)).height());
    const auto summary=summaryMetricsFor(&list,option.font,true,true);
    CHECK(option.rect.height()>=summary.icon && summary.padding>=4);
    QImage row(option.rect.size(),QImage::Format_ARGB32);
    row.fill(Qt::transparent);
    QPainter paint(&row);
    delegate.paint(&paint,option,model.index(0,0));
    paint.end();
    CHECK(delivered==QIcon::Disabled);
    CHECK(row.pixelColor(summary.padding+summary.icon/2,option.rect.center().y())==QColor(90,100,110));
    option.direction=Qt::RightToLeft;
    row.fill(Qt::transparent);
    QPainter rtlPaint(&row);
    delegate.paint(&rtlPaint,option,model.index(0,0));
    rtlPaint.end();
    CHECK(row.pixelColor(option.rect.right()-summary.padding-summary.icon/2,option.rect.center().y())==QColor(90,100,110));
    qInfo("SMALLTHINGZ_SHARED_DESKTOP_METRIC_ROLES_PASS");
}

void verifyStatusSurface(smallthingz::DesktopUi &desktop)
{
    using namespace smallthingz;
    const auto previous=desktop.themeMode();
    for(auto mode:{ThemeMode::Light,ThemeMode::Dark}) {
        desktop.setThemeMode(mode);
        QApplication::processEvents();
        StatusSurface status;
        auto *title=status.findChild<QLabel*>("status-title");
        auto *detail=status.findChild<QLabel*>("status-detail");
        auto *mark=status.findChild<QLabel*>("status-mark");
        auto *progress=status.findChild<QProgressBar*>("status-progress");
        auto *button=status.findChild<QPushButton*>("status-action");
        CHECK(title && detail && mark && progress && button);
        StatusPresentation empty;
        empty.glyph=systemIcon(status,"view-grid",QStyle::SP_FileDialogListView);
        empty.title="No saved items";
        status.bind(empty);
        for(int width:{400,240}) {
            status.resize(width,260);status.show();QApplication::processEvents();
            CHECK(title->isVisible() && mark->isVisible() && !mark->pixmap().isNull());
            CHECK(detail->isHidden() && progress->isHidden() && button->isHidden());
            CHECK(status.accessibleName()=="No saved items");
            CHECK(!status.grab().isNull());
            const auto dir=qEnvironmentVariable("SMALLTHINGZ_UI_FIXTURE_DIR");
            if(!dir.isEmpty()) {
                QDir().mkpath(dir);
                const auto file=dir+QString("/empty-%1-%2.png").arg(mode==ThemeMode::Light?"light":"dark").arg(width);
                CHECK(status.grab().save(file));
            }
        }
        StatusPresentation loading;
        loading.kind=StatusKind::Loading;
        loading.accessibleDescription="Refreshing";
        status.bind(loading);
        CHECK(title->isHidden() && detail->isHidden() && mark->isHidden() && progress->isVisible() && button->isHidden());
        CHECK(status.accessibleName()=="Refreshing");
        StatusPresentation failure;
        failure.kind=StatusKind::Error;
        failure.glyph=systemIcon(status,"dialog-warning",QStyle::SP_MessageBoxWarning);
        failure.title="Connection unavailable";
        failure.detail="Could not reach the device.";
        failure.actionText="Retry";
        int retries=0;
        status.bind(failure,[&]{++retries;});
        QApplication::processEvents();
        CHECK(!progress->isVisible() && title->isVisible() && detail->isVisible() && button->isVisible());
        CHECK(detail->text()=="Could not reach the device." && button->text()=="Retry");
        button->click();CHECK(retries==1);
        const auto glyphKey=mark->pixmap().cacheKey();
        status.bind(failure,[&]{retries+=2;});
        CHECK(mark->pixmap().cacheKey()==glyphKey);
        button->click();CHECK(retries==3);
        CHECK(!status.grab().isNull());
        const auto dir=qEnvironmentVariable("SMALLTHINGZ_UI_FIXTURE_DIR");
        if(!dir.isEmpty()) {
            const auto file=dir+QString("/error-%1.png").arg(mode==ThemeMode::Light?"light":"dark");
            CHECK(status.grab().save(file));
        }
        status.bind(empty);CHECK(button->isHidden() && progress->isHidden());
    }
    desktop.setThemeMode(previous);
}
void verifyProgressivePresentation()
{
    using namespace smallthingz;
    QWidget page;
    auto *layout=new QVBoxLayout(&page);
    auto *ready=new QPushButton("Ready item",&page);
    auto *status=new StatusSurface(StatusPlacement::Inline,&page);
    auto *skeleton=new PreviewPlaceholder("Message body loading",3,&page);
    layout->addWidget(ready);layout->addWidget(status);layout->addWidget(skeleton);layout->addStretch();
    page.resize(320,300);page.show();QApplication::processEvents();
    auto *progress=status->findChild<QProgressBar*>("status-progress");
    CHECK(progress);
    int clicks=0;
    QObject::connect(ready,&QPushButton::clicked,&page,[&]{
        ++clicks;
        StatusPresentation pending;pending.kind=StatusKind::Partial;pending.accessibleDescription="Loading more";
        status->bind(pending);
    });
    ready->click();
    // First feedback synchronously binds on the real action, before processing
    // another event. Existing ready content remains enabled and attached.
    CHECK(clicks==1&&progress->isVisible()&&ready->isEnabled()&&ready->parentWidget()==&page);
    ready->click();CHECK(clicks==2);
    CHECK(!skeleton->grab().isNull()&&skeleton->accessibleName()=="Message body loading");
    for(int width:{300,220}) {
        page.resize(width,300);QApplication::processEvents();
        CHECK(progress->isVisible()&&ready->isVisible()&&ready->isEnabled());
        CHECK(status->height()<page.height()/2);
        const auto dir=qEnvironmentVariable("SMALLTHINGZ_UI_FIXTURE_DIR");
        if(!dir.isEmpty())CHECK(page.grab().save(dir+QString("/partial-%1.png").arg(width)));
    }
    qInfo("SMALLTHINGZ_SHARED_PROGRESSIVE_PRESENTATION_PASS");
}
}

int main(int argc, char **argv)
{
    QApplication app(argc, argv);
    app.setStyle("Fusion");
    if(app.arguments().contains("--desktop-metric-roles-only")){
        smallthingz::DesktopUi desktop(app);
        verifySharedDesktopMetricRoles();
        verifyStatusSurface(desktop);
        verifyProgressivePresentation();
        return 0;
    }
    using namespace smallthingz;
    {
        QWidget host;
        QFormLayout form(&host);
        compactForm(form);
        CHECK(form.fieldGrowthPolicy() == QFormLayout::AllNonFixedFieldsGrow);
        CHECK(form.verticalSpacing() > 0);
        SummaryDelegate delegate;
        QStyleOptionViewItem row;
        QStandardItemModel model;
        auto *item=new QStandardItem("Title");
        const QFont large(app.font().family(),22);
        item->setFont(large);item->setData("Detail",SummaryDelegate::Subtitle);
        model.appendRow(item);
        const auto two=delegate.sizeHint(row,model.index(0,0)).height();
        const auto m=summaryMetricsFor(nullptr,large,true,false);
        CHECK(two>=m.titleHeight+m.detailHeight+m.lineGap && two==m.height);
        item->setData(QString(),SummaryDelegate::Subtitle);
        CHECK(delegate.sizeHint(row,model.index(0,0)).height()<two);
    }
    QWidget owner;
    ChromeMenu popup(&owner);
    popup.addAction("Open");
    owner.show();
    popup.show();
    app.processEvents();
    auto oldRules = popup.styleSheet();
    auto theme = app.palette();
    theme.setColor(QPalette::Window, QColor(20, 40, 60));
    theme.setColor(QPalette::WindowText, QColor(220, 240, 160));
    app.setPalette(theme);
    refreshTooltipPalette(theme);
    for (int i=0; i<4; ++i) app.processEvents();
    CHECK(!popup.chromeRefreshPending() && popup.styleSheet() != oldRules);
    CHECK(popup.grab().toImage().pixelColor(2,2).rgb() == QColor(32,52,66).rgb());
    CHECK(QToolTip::palette().color(QPalette::Inactive, QPalette::ToolTipBase).rgb()
          == QColor(32,52,66).rgb());
    popup.hide();
    app.setPalette(app.style()->standardPalette());

    OverviewViewport view{{106,80}, 20, 60};
    QList<QRect> cards{{0,0,100,60}, {0,60,100,60}, {0,120,100,60}};
    CHECK(view.visibleRange(cards) == std::make_pair(1,2));
    CHECK(view.indexAt(cards,{0,20}) == 1 && view.indexAt(cards,{100,20}) == -1);
    CHECK(view.indexAt(cards,{0,19}) == -1);
    CHECK(view.closeRect(view.map(cards[1])) == QRect(81,20,19,19));
    CHECK(view.closeRect({0,0,12,12}).isEmpty());
    QScrollBar bar;
    auto slim = new OverviewScrollStyle;
    slim->setParent(&bar);
    bar.setStyle(slim);
    bar.setRange(0,120);
    bar.resize(view.scrollWidth(),60);
    auto pixels = bar.grab().toImage();
    bar.setValue(120);
    CHECK(view.scrollWidth() == 6 && !pixels.isNull() && pixels != bar.grab().toImage());

    Panel panel(Surface::Chrome);
    panel.resize(64, 32);
    auto palette = panel.palette();
    auto before = panel.grab().toImage().pixel(1, 1);
    palette.setColor(QPalette::Window, QColor(20, 40, 60));
    palette.setColor(QPalette::WindowText, QColor(220, 240, 160));
    panel.setPalette(palette);
    auto after = panel.grab().toImage().pixel(1, 1);
    CHECK(before != after && surface(palette, Surface::Chrome).rgb() == QColor(32, 52, 66).rgb());
    for (auto role : {Surface::Content, Surface::Side, Surface::Chrome}) {
        Panel flat(role);
        flat.resize(64, 32);
        flat.setPalette(palette);
        const auto image = flat.grab().toImage();
        const auto fill = surface(palette, role).rgb();
        for (int y = 0; y < image.height(); ++y)
            for (int x = 0; x < image.width(); ++x)
                CHECK(image.pixelColor(x, y).rgb() == fill);
    }
    CHECK(surface(palette, Surface::Content) == palette.base().color());
    CHECK(surface(palette, Surface::Side) != surface(palette, Surface::Chrome));

    IconButton button("Open", "missing-test-icon", QStyle::SP_DirOpenIcon, &panel);
    CHECK(!button.icon().isNull() && button.accessibleName() == "Open");
    int gap = panel.box()->spacing();
    int side = button.iconSize().width();
    auto font = panel.font();
    font.setPixelSize(panel.fontMetrics().height() * 3);
    panel.setFont(font);
    CHECK(panel.box()->spacing() > gap && button.iconSize().width() > side);

    QScrollArea area;
    auto content = new Panel(Surface::Content);
    scrollContent(area, content);
    CHECK(area.widget() == content && area.widgetResizable());
    QListWidget list;
    QMenu menu;
    QProxyStyle custom;
    QListWidget customList;
    QMenu customMenu;
    customList.setStyle(&custom);
    customMenu.setStyle(&custom);
    const auto frame = customList.frameShape();
    compact(customList);
    compact(customMenu);
    CHECK(customList.style() == &custom && customMenu.style() == &custom);
    CHECK(customList.frameShape() == frame);
    compact(list);
    const auto firstStyle = list.style();
    compact(list);
    CHECK(list.style() == firstStyle);
    compact(menu);
    CHECK(list.verticalScrollMode() == QAbstractItemView::ScrollPerPixel);
    CHECK(list.style() != app.style() && menu.style() != app.style());

    auto checkFill = [&](QWidget &widget, QStyle::ControlElement element, QStyleOption &opt) {
        QImage image(100, 24, QImage::Format_RGB32);
        image.fill(palette.window().color());
        QPainter painter(&image);
        opt.rect = image.rect();
        opt.palette = palette;
        opt.state = QStyle::State_Enabled | QStyle::State_Selected;
        widget.style()->drawControl(element, &opt, &painter, &widget);
        painter.end();
        for (int y = 0; y < image.height(); ++y)
            for (int x = 0; x < image.width(); ++x)
                CHECK(image.pixel(x, y) == palette.highlight().color().rgb());
    };
    QStyleOptionMenuItem action;
    action.menuItemType = QStyleOptionMenuItem::Normal;
    checkFill(menu, QStyle::CE_MenuItem, action);
    QStyleOptionViewItem row;
    checkFill(list, QStyle::CE_ItemViewItem, row);
}
