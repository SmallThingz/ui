#include <smallthingz/pane.hpp>
#include <QApplication>
#include <QLabel>
#include <QListView>
#include <QLineEdit>
#include <QPointer>
#include <QScrollBar>

#define CHECK(expr) do { if (!(expr)) qFatal("Failed: " #expr); } while (false)

int main(int argc, char **argv)
{
    QApplication app(argc, argv);
    using namespace smallthingz;
    QPointer<QWidget> body = new QWidget;
    body->setMinimumHeight(800);
    {
        Pane pane(QString(150, 'W'), body);
        auto *action = new IconButton("Close", "window-close", QStyle::SP_TitleBarCloseButton);
        pane.header()->addWidget(action);
        pane.resize(160, 180);
        pane.show();
        app.processEvents();
        auto *area = pane.findChild<QScrollArea *>();
        auto *heading = pane.findChild<QLabel *>();
        CHECK(area && area->widget() == body && area->widgetResizable());
        CHECK(area->frameShape() == QFrame::NoFrame);
        CHECK(heading && heading->accessibleName() == pane.title());
        CHECK(pane.width() == 160 && pane.rect().contains(action->geometry()));
        CHECK(!heading->geometry().intersects(action->geometry()));
        const auto position = heading->pos();
        auto *bar = area->verticalScrollBar();
        CHECK(bar->maximum() > 0);
        bar->setValue(bar->maximum());
        CHECK(heading->pos() == position && body->y() < 0);
        pane.setTitle("<b>Details</b>");
        CHECK(pane.accessibleName() == pane.title());
        CHECK(heading->textFormat() == Qt::PlainText);

        auto palette = pane.palette();
        palette.setColor(QPalette::Window, Qt::darkBlue);
        palette.setColor(QPalette::Base, Qt::black);
        pane.setPalette(palette);
        const auto snapshot = pane.grab().toImage();
        const auto fill = surface(pane.palette(), Surface::Side);
        const auto pixel = snapshot.pixelColor(snapshot.width()/2, snapshot.height()/2);
        CHECK(pixel.alpha() == fill.alpha() && qAbs(pixel.red()-fill.red()) <= 9
              && qAbs(pixel.green()-fill.green()) <= 9 && qAbs(pixel.blue()-fill.blue()) <= 9);
    }
    CHECK(body.isNull());

    auto *fields = new QWidget;
    auto *rows = new QVBoxLayout(fields);
    for (int i = 0; i < 20; ++i)
        rows->addWidget(new QLineEdit);
    Pane keyboard("Fields", fields);
    keyboard.resize(180, 160);
    keyboard.show();
    keyboard.activateWindow();
    app.processEvents();
    auto *last = rows->itemAt(rows->count() - 1)->widget();
    last->setFocus(Qt::TabFocusReason);
    app.processEvents();
    auto *viewport = keyboard.findChild<QScrollArea *>()->viewport();
    CHECK(last->hasFocus());
    CHECK(viewport->rect().contains(last->mapTo(viewport, last->rect().center())));

    auto *view = new QListView;
    Pane list("Items", view);
    CHECK(view->parentWidget() == &list);
    CHECK(list.findChildren<QAbstractScrollArea *>().size() == 1);
}
