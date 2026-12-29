#pragma once

#include "DictApi.hpp"
#include "LibraryStore.hpp"
#include <QtWidgets>

// A separate, read-only window. No reader session, history writes or downloads.
class QuickLookup final : public QDialog {
    std::unique_ptr<DictApi> api_;
    QLineEdit *input_ = new QLineEdit(this);
    QTreeWidget *matches_ = new QTreeWidget(this);
    QTextBrowser *definition_ = new QTextBrowser(this);

    void define(QTreeWidgetItem *item) {
        if (!item) return;
        try {
            auto entries = QJsonDocument::fromJson(api_->lookup(item->text(0))).object()["entries"].toArray();
            QString html;
            for (const QJsonValue entry : entries) {
                if (entry["language"].toString() != item->text(1)) continue;
                for (const QJsonValue section : entry["sections"].toArray()) {
                    int n = 0;
                    for (const QJsonValue block : section["blocks"].toArray()) {
                        if (block["kind"] != "definition") continue;
                        if (!n) html += "<b>" + section["title"].toString().toHtmlEscaped() + "</b>";
                        html += "<p>" + QString::number(++n) + ". ";
                        for (const QJsonValue span : block["spans"].toArray())
                            html += span["text"].toString().toHtmlEscaped();
                        html += "</p>";
                    }
                }
            }
            definition_->setHtml(html.isEmpty() ? tr("No definition") : html);
        } catch (const DictApiError &) { definition_->setPlainText(tr("Cannot read this word")); }
    }
    void focusWord() {
        auto *item = matches_->currentItem();
        if (!item || matches_->isHidden()) return;
        const QSignalBlocker block(input_);
        input_->setText(item->text(0));
        input_->selectAll();
        matches_->hide();
        input_->setFocus();
        definition_->verticalScrollBar()->setValue(0);
    }
    void search() {
        matches_->clear();
        const auto query = input_->text().trimmed();
        definition_->clear();
        matches_->setVisible(!query.isEmpty());
        if (query.isEmpty()) return;
        try {
            const auto result = QJsonDocument::fromJson(api_->search(query, 24)).object();
            for (const QJsonValue match : result["matches"].toArray())
                new QTreeWidgetItem(matches_, {match["title"].toString(), match["language"].toString()});
            if (matches_->topLevelItemCount()) matches_->setCurrentItem(matches_->topLevelItem(0));
            else definition_->setPlainText(tr("No matches"));
        } catch (const DictApiError &) { definition_->setPlainText(tr("Search failed")); }
    }
public:
    QuickLookup(QString root, const QString &word) {
        setWindowFlag(Qt::WindowStaysOnTopHint);
        setWindowTitle(tr("Quick definition"));
        resize(440, 320);
        input_->setInputMethodHints(Qt::ImhNoPredictiveText);
        input_->setPlaceholderText(tr("Search words"));
        input_->setClearButtonEnabled(true);
        matches_->setFrameShape(QFrame::NoFrame);
        matches_->setColumnCount(2);
        matches_->setHeaderHidden(true);
        matches_->setRootIsDecorated(false);
        matches_->header()->setStretchLastSection(false);
        matches_->header()->setSectionResizeMode(0, QHeaderView::Stretch);
        matches_->header()->setSectionResizeMode(1, QHeaderView::ResizeToContents);
        matches_->setMaximumHeight(fontMetrics().height()*5);
        matches_->hide();
        definition_->setFrameShape(QFrame::NoFrame);
        auto *layout = new QVBoxLayout(this);
        layout->setContentsMargins(3, 3, 3, 3);
        layout->setSpacing(2);
        definition_->document()->setDocumentMargin(2);
        layout->addWidget(input_);
        layout->addWidget(matches_);
        layout->addWidget(definition_, 1);
        if (root.isEmpty()) root = QSettings().value("reader/root",
            QStandardPaths::writableLocation(QStandardPaths::AppDataLocation) + "/dictionaries").toString();
        try {
            LibraryStorage::recoverPendingMutation(root);
            api_ = std::make_unique<DictApi>(root);
            api_->select({}, "library");
        } catch (const std::exception &) {
            input_->setEnabled(false);
            definition_->setPlainText(tr("Open WikiDict to add a dictionary."));
            return;
        }
        connect(input_, &QLineEdit::returnPressed, this, &QuickLookup::focusWord);
        connect(matches_, &QTreeWidget::itemActivated, this, &QuickLookup::focusWord);
        connect(input_, &QLineEdit::textChanged, this, &QuickLookup::search);
        connect(matches_, &QTreeWidget::currentItemChanged, this, &QuickLookup::define);
        for (const auto key : {Qt::Key_Up, Qt::Key_Down}) {
            auto *move = new QShortcut(QKeySequence(key), input_);
            move->setContext(Qt::WidgetShortcut);
            connect(move, &QShortcut::activated, this, [this,key] {
                if (matches_->isHidden()) {
                    auto *bar = definition_->verticalScrollBar();
                    bar->triggerAction(key == Qt::Key_Down ? QAbstractSlider::SliderSingleStepAdd
                                                           : QAbstractSlider::SliderSingleStepSub);
                    return;
                }
                const int i = matches_->indexOfTopLevelItem(matches_->currentItem());
                if (auto *item = matches_->topLevelItem(i + (key == Qt::Key_Down ? 1 : -1)))
                    matches_->setCurrentItem(item);
            });
        }
        input_->setText(word);
        input_->selectAll();
        input_->setFocus();
    }
};
