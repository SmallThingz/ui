#include <smallthingz/bettermail/desktop_layout.hpp>
#include <smallthingz/bettermail/desktop_widgets.hpp>
#include <cstdlib>

namespace {
void require(bool condition) { if (!condition) std::abort(); }
struct Settings {
    int lines = 2;
    bool sender = true;
    bool portraits = true;
    int messageLines() const { return lines; }
    bool senderFirst() const { return sender; }
    bool avatars() const { return portraits; }
    MailListPresentation::DateMode dateMode() const { return MailListPresentation::DateMode::Contextual; }
};
}

int main(int argc, char **argv) {
    QApplication app(argc, argv);
    for (const bool dark : {true, false}) {
        for (const bool cursor : {true, false}) {
            QPalette palette;
            palette.setColor(QPalette::Base, dark ? Qt::black : Qt::white);
            palette.setColor(QPalette::Text, dark ? Qt::white : Qt::black);
            palette.setColor(QPalette::Highlight, QColor(dark ? "#ebdaff" : "#308cc6"));
            palette.setColor(QPalette::HighlightedText, Qt::white);
            smallthingz::bettermail::selectMessagePalette(palette, cursor);
            const auto paper = MailReaderColors::luminance(palette.highlight().color()) + .05;
            const auto ink = MailReaderColors::luminance(palette.highlightedText().color()) + .05;
            require(qMax(paper, ink) / qMin(paper, ink) >= 4.5);
        }
    }
    Settings settings;
    QListWidget rows;
    auto *row = new QListWidgetItem(&rows);
    using namespace MailListPresentation;
    row->setData(Qt::UserRole + 5, "stable-fixture-key");
    row->setData(NameRole, "Fixture Sender");
    row->setData(AddressRole, "fixture@example.invalid");
    row->setData(RawSubjectRole, "Fixture subject");
    row->setData(PreviewRole, "Fixture preview content that wraps within the message row.");
    row->setData(ReadRole, false);
    row->setData(StarRole, true);
    const QDate today(2026, 12, 26);
    const QDateTime stamp(today, QTime(12, 34));
    row->setData(TimestampRole, stamp.toMSecsSinceEpoch());
    refresh(*row, true, DateMode::Contextual, true, QLocale::c(), today);
    require(row->data(Qt::UserRole + 5).toString() == "stable-fixture-key");
    require(row->data(SenderRole).toString() == "Fixture Sender");
    require(row->data(SubjectRole).toString().endsWith("Fixture subject"));
    require(row->data(Qt::AccessibleTextRole).toString().contains("Unread"));
    require(row->data(Qt::AccessibleTextRole).toString().contains("Starred"));
    require(row->text().contains("fixture@example.invalid"));
    refresh(*row, false, DateMode::Full, false, QLocale::c(), today);
    require(row->data(Qt::UserRole + 5).toString() == "stable-fixture-key");
    require(row->data(SenderRole).toString() == "fixture@example.invalid");
    require(row->text().startsWith("Fixture subject"));
    require(row->text().contains("Fixture Sender"));

    smallthingz::bettermail::MessageRow<Settings> delegate(&rows, settings);
    QStyleOptionViewItem option;
    option.initFrom(&rows);
    option.widget = &rows;
    option.rect = QRect(0, 0, 380, 120);
    const auto index = rows.model()->index(0, 0);
    const int stride = option.fontMetrics.lineSpacing() + 1;
    row->setData(PreviewRole, QString());
    const int compact = delegate.sizeHint(option, index).height();
    row->setData(PreviewRole, "  ");
    require(delegate.sizeHint(option, index).height() == compact);
    row->setData(PreviewRole, "Short");
    require(delegate.sizeHint(option, index).height() == compact + stride);
    row->setData(PreviewRole, QStringLiteral("Long preview ").repeated(24));
    const int regular = delegate.sizeHint(option, index).height();
    require(regular == compact + 2 * stride);
    settings.lines = 3;
    require(delegate.sizeHint(option, index).height() == regular + option.fontMetrics.lineSpacing() + 1);
    row->setData(PreviewRole, "Short");
    require(delegate.sizeHint(option, index).height() == compact + stride);
    require(summary("Subject", "  first\nsecond ") == "Subject – first second");
    require(summary("Subject", " ") == "Subject");
    // Check the pixels for each preview line, including the last one after clipping.
    const auto snippet = QStringLiteral("Line wrapping must preserve the final preview line. ").repeated(10);
    for (int width : {224, 520}) for (int lines : {2, 3}) for (bool selected : {false, true}) {
        settings.lines = lines;
        row->setData(PreviewRole, snippet);
        option.rect.setSize({width, delegate.sizeForWidth(option, index, width).height()});
        option.state.setFlag(QStyle::State_Selected, selected);
        auto render = [&](const QString &preview) {
            row->setData(PreviewRole, preview);
            QImage canvas(option.rect.size(), QImage::Format_ARGB32_Premultiplied);
            canvas.fill(Qt::transparent);
            QPainter paint(&canvas);
            delegate.paint(&paint, option, index);
            paint.end();
            return canvas;
        };
        const auto empty = render({});
        const auto filled = render(snippet);
        const int h = option.fontMetrics.lineSpacing();
        for (int i = 0; i < lines; ++i) {
            const QRect strip(0, qMax(2, h / 5) + (2 + i) * (h + 1) + 1, width, h - 1);
            require(filled.copy(strip) != empty.copy(strip));
        }
    }

    smallthingz::bettermail::MailSplitter split;
    auto *feed = new QWidget;
    auto *rail = new QWidget;
    auto *reader = new QWidget;
    auto *child = new QLineEdit(feed);
    auto *readerChild = new QLineEdit(reader);
    split.addWidget(rail);
    split.addWidget(feed);
    split.addWidget(reader);
    require(split.handle(1)->focusPolicy() == Qt::StrongFocus);
    require(!split.handle(1)->accessibleName().isEmpty());
    require(!MailDesktopLayout::compactReading(true, child, feed, rail, reader, true));
    require(MailDesktopLayout::compactReading(false, readerChild, feed, rail, reader, true));
    require(!MailDesktopLayout::compactReading(true, readerChild, feed, rail, reader, false));
    require(!smallthingz::bettermail::accountAvatar("fixture@example.invalid").isNull());
    return 0;
}
