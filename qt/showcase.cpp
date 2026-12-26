#include <smallthingz/widgets.hpp>
#include <smallthingz/pane.hpp>
#include <smallthingz/properties.hpp>
#include <smallthingz/task_status.hpp>
#include <QApplication>
#include <QLineEdit>
#include <QListWidget>

int main(int argc, char **argv)
{
    QApplication app(argc, argv);
    using namespace smallthingz;
    Panel window(Surface::Chrome);
    auto button = new IconButton("Actions", "open-menu", QStyle::SP_TitleBarMenuButton);
    auto menu = new QMenu(button);
    compact(*menu);
    menu->addAction("Close", &window, &QWidget::close);
    button->setMenu(menu);
    button->setPopupMode(QToolButton::InstantPopup);
    auto list = new QListWidget;
    compact(*list);
    for (int i = 1; i <= 50; ++i)
        list->addItem(QString("Item %1").arg(i));
    auto *items = new Pane("Items", list, &window, Surface::Content);
    items->header()->addWidget(button);
    window.box()->addWidget(items, 2);
    auto *form = new PropertiesForm;
    auto *name = form->addValue("&Name", {});
    auto *status = new TaskStatus;
    window.box()->addWidget(new Pane("Selection", form), 1);
    window.box()->addWidget(status);
    QObject::connect(list, &QListWidget::currentRowChanged, &window, [=](int row) {
        name->setText(list->currentItem() ? list->currentItem()->text() : QString());
        status->setMessage(QString("Position %1 of %2").arg(row + 1).arg(list->count()));
        status->setProgress(row + 1, list->count());
    });
    list->setCurrentRow(0);
    window.show();
    if (app.arguments().contains("--smoke")) {
        window.resize(200, 320);
        list->setCurrentRow(49);
        app.processEvents();
        return window.grab().isNull() || name->text() != "Item 50"
            || status->message() != "Position 50 of 50";
    }
    return app.exec();
}
