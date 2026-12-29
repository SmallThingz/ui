#pragma once
#include "cache_presentation.hpp"
#include <QtWidgets>

class MailStorageChart final : public QWidget {
    class CacheRing final : public QLabel {
    public:
        MailCachePresentation::Totals totals{};
        static QColor color(int index, const QPalette &palette) {
            static constexpr QRgb light[]{0x2463cc, 0x00856c, 0xb04f0b};
            static constexpr QRgb dark[]{0x83b4ff, 0x50d6b2, 0xffae64};
            return QColor::fromRgb((palette.window().color().lightness() > 128 ? light : dark)[index]);
        }
        QSize sizeHint() const override {
            const int side = qMax(8 * fontMetrics().height(), QLabel::sizeHint().width() * 3 / 2);
            return {side, side};
        }
        QSize minimumSizeHint() const override { return sizeHint(); }
        void paintEvent(QPaintEvent *event) override {
            QLabel::paintEvent(event);
            QPainter p(this);
            p.setRenderHint(QPainter::Antialiasing);
            const int side = qMin(width(), height());
            const int stroke = qMax(1, side / 9);
            QRect ring(0, 0, side - stroke - 2, side - stroke - 2);
            ring.moveCenter(rect().center());
            const auto total = MailCachePresentation::total(totals);
            if (!total) {
                p.setPen(QPen(palette().mid().color(), stroke));
                p.drawEllipse(ring);
                return;
            }
            int start = 0;
            double sum = 0;
            for (size_t i = 0; i < visibleKinds; ++i) {
                if (!totals[i]) continue;
                sum += totals[i];
                const int end = qRound(5760. * sum / total);
                p.setPen(QPen(color(i, palette()), stroke, Qt::SolidLine, Qt::FlatCap));
                p.drawArc(ring, 1440 - start, start - end);
                start = end;
            }
        }
    };
    CacheRing *storage = new CacheRing;
public:
    static constexpr size_t visibleKinds = MailCachePresentation::Other;
    struct CacheEntry { qint64 modified, bytes; };
    using Items = std::array<QVector<CacheEntry>, visibleKinds>;
private:
    class CacheItems final : public QAbstractListModel {
        QVector<CacheEntry> entries;
    public:
        using QAbstractListModel::QAbstractListModel;
        int rowCount(const QModelIndex &parent = {}) const override { return parent.isValid() ? 0 : entries.size(); }
        QVariant data(const QModelIndex &index, int role) const override {
            if (role != Qt::DisplayRole || !checkIndex(index, CheckIndexOption::IndexIsValid)) return {};
            const auto &entry = entries.at(index.row());
            const QLocale locale;
            return locale.toString(QDateTime::fromMSecsSinceEpoch(entry.modified), QLocale::ShortFormat)
                + " · " + locale.formattedDataSize(entry.bytes);
        }
        void replace(QVector<CacheEntry> items) {
            beginResetModel();
            entries = std::move(items);
            endResetModel();
        }
    };
    std::array<QToolButton *, visibleKinds> legend{};
    std::array<QLabel *, visibleKinds> categories{};
    std::array<CacheItems *, visibleKinds> inventories{};
    void updateLegend() {
        for (size_t i = 0; i < legend.size(); ++i) {
            QPixmap dot(32, 32);
            dot.fill(Qt::transparent);
            QPainter p(&dot);
            p.setRenderHint(QPainter::Antialiasing);
            p.setPen(Qt::NoPen);
            p.setBrush(CacheRing::color(i, palette()));
            p.drawEllipse(4, 4, 24, 24);
            p.end();
            legend[i]->setIcon(QIcon(dot));
        }
    }

    QBoxLayout *chart = new QBoxLayout(QBoxLayout::TopToBottom, this);
    QVBoxLayout *rows = new QVBoxLayout;
    std::array<QLabel *, visibleKinds> counts{};
    void arrange() {
        const int needed = storage->sizeHint().width() + chart->spacing() + rows->minimumSize().width();
        chart->setDirection(MailCachePresentation::total(storage->totals) && width() >= needed ? QBoxLayout::LeftToRight : QBoxLayout::TopToBottom);
    }
    void changeEvent(QEvent *event) override {
        QWidget::changeEvent(event);
        if (event->type() == QEvent::PaletteChange) updateLegend();
    }
    void resizeEvent(QResizeEvent *event) override {
        QWidget::resizeEvent(event);
        arrange();
    }
public:
    QSize minimumSizeHint() const override {
        return {qMax(storage->sizeHint().width(), rows->minimumSize().width()), chart->minimumSize().height()};
    }
    explicit MailStorageChart(const QFont &font) {
        storage->setObjectName("mailCacheSize");
        storage->setAccessibleName(tr("Cache size"));
        storage->setAlignment(Qt::AlignCenter);
        storage->setFont(font);
        storage->setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
        chart->setContentsMargins(0, 0, 0, 0);
        chart->setSpacing(fontMetrics().height());
        chart->addWidget(storage, 0, Qt::AlignCenter);
        chart->addLayout(rows, 1);
        const QStringList descriptions{tr("Folder and message lists"), tr("Copies including attachments"), tr("Images loaded from the web")};
        const QStringList objects{"mailCacheMetadata", "mailCacheOffline", "mailCacheImages"};
        const QStringList labels{tr("Mailbox metadata"), tr("Offline messages"), tr("Remote images")};
        for (size_t i = 0; i < categories.size(); ++i) {
            auto *heading = legend[i] = new QToolButton;
            heading->setObjectName(objects.at(i) + "Heading");
            heading->setText(labels.at(i) + "  ▸");
            heading->setAccessibleName(labels.at(i));
            heading->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
            heading->setAutoRaise(true);
            heading->setCheckable(true);
            auto *amount = categories[i] = new QLabel;
            amount->setObjectName(objects.at(i));
            amount->setAlignment(Qt::AlignRight | Qt::AlignVCenter);
            auto *count = counts[i] = new QLabel;
            count->setObjectName(objects.at(i) + "Count");
            count->setTextFormat(Qt::PlainText);
            count->setIndent(heading->iconSize().width() + 8);
            auto *row = new QGridLayout;
            row->setVerticalSpacing(0);
            row->addWidget(heading, 0, 0, Qt::AlignLeft);
            row->addWidget(amount, 0, 1);
            row->addWidget(count, 1, 0, 1, 2);
            rows->addLayout(row);
            auto *list = new QListView;
            list->setObjectName(objects.at(i) + "Items");
            list->setAccessibleName(labels.at(i));
            list->setUniformItemSizes(true);
            list->setModel(inventories[i] = new CacheItems(list));
            list->hide();
            auto *note = new QLabel(descriptions.at(i) + tr(". Newest files first."));
            note->setWordWrap(true);
            note->hide();
            rows->addWidget(note);
            rows->addWidget(list);
            connect(heading, &QToolButton::toggled, list, [heading, list, note, label = labels.at(i)](bool open) {
                heading->setText(label + (open ? "  ▾" : "  ▸"));
                if (open) {
                    const int rows = qMin(6, list->model()->rowCount());
                    list->setFixedHeight(rows * list->sizeHintForRow(0) + 2 * list->frameWidth());
                }
                note->setVisible(open);
                list->setVisible(open);
            });
        }
        updateLegend();
    }

    void present(const MailCachePresentation::Totals &totals, Items items, const QString &status = {}) {
        storage->totals = totals;
        const auto total = MailCachePresentation::total(totals);
        const QLocale locale;
        storage->setText(status.isEmpty() ? locale.formattedDataSize(total) : status);
        storage->update();
        for (size_t i = 0; i < visibleKinds; ++i) {
            const bool visible = totals[i] > 0;
            legend[i]->setChecked(false);
            inventories[i]->replace(std::move(items[i]));
            legend[i]->setVisible(visible);
            categories[i]->setVisible(visible);
            counts[i]->setVisible(visible);
            if (!visible) continue;
            categories[i]->setText(locale.formattedDataSize(totals[i]));
            legend[i]->setAccessibleDescription(categories[i]->text());
            const int files = inventories[i]->rowCount();
            const double percent = 100. * totals[i] / total;
            const QString share = percent < 0.1 ? tr("<0.1%") : locale.toString(percent, 'f', 1) + locale.percent();
            const auto count = files == 1 ? tr("1 file") : tr("%1 files").arg(locale.toString(files));
            counts[i]->setText(count + " · " + share);
        }
        rows->invalidate();
        arrange();
    }
};
