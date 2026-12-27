#include <smallthingz/ui.hpp>
#include <smallthingz/desktop_ui.hpp>

using namespace smallthingz;

int main(int argc, char **argv)
{
    QApplication app(argc, argv);
    DesktopUi desktop(app);
    Panel window(Surface::Chrome);
    window.setWindowTitle("SmallThingz Widgets");
    auto theme = new QComboBox;
    theme->addItems({"System", "Light", "Dark"});
    theme->setAccessibleName("Theme");
    QObject::connect(theme, &QComboBox::currentIndexChanged, &window, [&](int index) {
        desktop.setThemeMode(ThemeMode(index));
    });

    auto split = new QSplitter;
    split->setChildrenCollapsible(false);
    window.box()->addWidget(split, 1);
    auto list = new QListWidget;
    useSlimBars(*list, "components");
    list->addItems({"Panel", "Pane", "IconButton", "PropertiesForm", "TaskStatus", "MailList"});
    split->addWidget(new Pane("Widgets", list));

    auto examples = new QStackedWidget;
    auto preview = new Pane("Preview", examples, nullptr, Surface::Content);
    preview->header()->addWidget(theme);
    split->addWidget(preview);
    auto surfaces = new QWidget;
    auto layout = new QVBoxLayout(surfaces);
    layout->setContentsMargins(0, 0, 0, 0);
    for (auto role : {Surface::Content, Surface::Side, Surface::Chrome}) {
        auto panel = new Panel(role);
        auto name = role == Surface::Content ? "Content" : role == Surface::Side ? "Side" : "Chrome";
        panel->box()->addWidget(new QLabel(name));
        layout->addWidget(panel);
    }
    examples->addWidget(surfaces);

    auto items = new QListWidget;
    for (int i = 1; i <= 50; ++i) items->addItem(QString("Item %1").arg(i));
    useSlimBars(*items, "items");
    examples->addWidget(new Pane("Scrollable list", items));

    auto icons = new Panel(Surface::Side, nullptr, QBoxLayout::LeftToRight);
    auto previous = new IconButton("Previous", "go-previous", QStyle::SP_ArrowBack);
    auto next = new IconButton("Next", "go-next", QStyle::SP_ArrowForward);
    icons->box()->addStretch();
    icons->box()->addWidget(previous);
    icons->box()->addWidget(next);
    icons->box()->addStretch();
    QObject::connect(previous, &QToolButton::clicked, list, [list]{ list->setCurrentRow(1); });
    QObject::connect(next, &QToolButton::clicked, list, [list]{ list->setCurrentRow(3); });
    examples->addWidget(icons);

    auto form = new PropertiesForm;
    form->addField("&Name", new QLineEdit("Example"));
    form->addValue("&Library", "SmallThingz::Widgets");
    form->addField("&Enabled", new QCheckBox);
    examples->addWidget(form);

    auto progress = new Panel(Surface::Side);
    auto status = new TaskStatus;
    auto slider = new QSlider(Qt::Horizontal);
    slider->setAccessibleName("Completed items");
    slider->setRange(0, 100);
    QObject::connect(slider, &QSlider::valueChanged, status, [status](int value){
        status->setMessage(QString("%1 of 100 items").arg(value));
        status->setProgress(value, 100);
    });
    slider->setValue(35);
    progress->box()->addWidget(status);
    progress->box()->addWidget(slider);
    progress->box()->addStretch();
    examples->addWidget(progress);

    auto mail = new MailList(MailRowDelegate::Message);
    auto messages = new QStandardItemModel(mail);
    for (auto subject : {"Design notes", "Release checklist", "New icons"}) {
        auto item = new QStandardItem(subject);
        item->setData("Studio", SenderRole);
        item->setData("10:30", DateTextRole);
        item->setData(messages->rowCount() == 0, UnreadRole);
        messages->appendRow(item);
    }
    mail->setModel(messages);
    examples->addWidget(mail);

    QObject::connect(list, &QListWidget::currentRowChanged, examples, &QStackedWidget::setCurrentIndex);
    list->setCurrentRow(0);
    split->setSizes({150, 390});
    window.resize(560, 280);
    window.show();
    if (app.arguments().contains("--smoke")) {
        if (examples->count() != list->count()) return 1;
        for (int i = 0; i < list->count(); ++i) {
            list->setCurrentRow(i);
            app.processEvents();
            if (examples->currentIndex() != i || window.grab().isNull()) return 1;
        }
        slider->setValue(50);
        return status->message() != "50 of 100 items";
    }
    return app.exec();
}
