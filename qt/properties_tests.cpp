#include <smallthingz/properties.hpp>
#include <QApplication>
#include <QLabel>
#include <QLineEdit>
#include <QPointer>

#define CHECK(condition) do { if (!(condition)) qFatal("Failed: %s", #condition); } while (false)

int main(int argc, char **argv)
{
    QApplication app(argc, argv);
    QPointer<QLineEdit> editor = new QLineEdit;
    {
        smallthingz::PropertiesForm form;
        editor->setAccessibleName(QStringLiteral("Custom name"));
        editor->setMinimumWidth(140);
        auto *caption = form.addField(QStringLiteral("&Display name"), editor);
        CHECK(caption->buddy() == editor.data());
        CHECK(caption->textFormat() == Qt::PlainText);
        CHECK(editor->accessibleName() == QStringLiteral("Custom name"));
        const QString path = QStringLiteral("<root>/") + QString(35000, QLatin1Char('x'));
        auto *value = form.addValue(QStringLiteral("Location"), path);
        CHECK(value->isReadOnly() && value->cursorPosition() == 0);
        value->selectAll();
        CHECK(value->selectedText() == path);
        form.resize(640, 320);
        form.show();
        app.processEvents();
        CHECK(caption->geometry().right() < editor->x());
        CHECK(caption->geometry().bottom() >= editor->y());

        form.resize(170, 320);
        app.processEvents();
        CHECK(form.width() == 170);
        CHECK(caption->geometry().bottom() < editor->y());
        CHECK(form.rect().contains(editor->geometry()));
        CHECK(form.rect().contains(value->geometry()));

        form.setLayoutDirection(Qt::RightToLeft);
        form.resize(640, 320);
        app.processEvents();
        CHECK(editor->geometry().right() < caption->x());
    }
    CHECK(!editor);
}
