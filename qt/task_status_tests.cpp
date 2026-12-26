#include <smallthingz/task_status.hpp>
#include <QApplication>
#include <QClipboard>
#include <QLabel>
#include <QProgressBar>

#define CHECK(condition) do { if (!(condition)) qFatal("Failed: %s", #condition); } while (false)

int main(int argc, char **argv)
{
    QApplication app(argc, argv);
    smallthingz::TaskStatus status;
    auto *label = status.findChild<QLabel *>();
    auto *bar = status.findChild<QProgressBar *>();
    auto *copy = status.copyButton();
    CHECK(label && bar && bar->isHidden() && !copy->isEnabled());
    CHECK(!bar->accessibleName().isEmpty() && !copy->accessibleName().isEmpty());
    CHECK(copy->focusPolicy() & Qt::TabFocus);

    auto *clipboard = QApplication::clipboard();
    clipboard->setText(QStringLiteral("unchanged"));
    const QString message = QStringLiteral("<b>First</b>\n  ") + QString(200, QLatin1Char('a'));
    status.setMessage(message);
    status.setProgress(0, 0);
    status.resize(120, 80);
    status.show();
    app.processEvents();
    CHECK(status.width() == 120 && bar->isVisible() && bar->maximum() == 0);
    CHECK(label->textFormat() == Qt::PlainText && label->accessibleName() == message);
    CHECK(label->text().size() < message.size() && !label->toolTip().isEmpty());
    CHECK(clipboard->text() == QStringLiteral("unchanged"));
    copy->click();
    CHECK(clipboard->text() == message);

    status.setProgress(12, 10);
    CHECK(bar->maximum() == 10 && bar->value() == 10);
    status.setProgress(-1, 10);
    CHECK(bar->value() == 0);
    status.clearProgress();
    CHECK(bar->isHidden());
    status.setMessage(QStringLiteral("OK"));
    CHECK(label->text() == status.message() && label->toolTip().isEmpty());
    status.setMessage({});
    CHECK(!copy->isEnabled() && label->text().isEmpty());
    copy->click();
    CHECK(clipboard->text() == message);
}
