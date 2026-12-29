#include "LibraryDialog.hpp"
#include "DictApi.hpp"

#include <QComboBox>
#include <QAbstractTableModel>
#include <QPropertyAnimation>
#include <QDebug>
#include <QDir>
#include <QElapsedTimer>
#include <QFileDialog>
#include <QFileInfo>
#include <QHeaderView>
#include <QInputDialog>
#include <QLabel>
#include <QLineEdit>
#include <QLocale>
#include <QMessageBox>
#include <QNetworkAccessManager>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QProgressBar>
#include <QPushButton>
#include <QSettings>
#include <QSet>
#include <QStandardPaths>
#include <QStorageInfo>
#include <QTemporaryFile>
#include <QThread>
#include <QTimer>
#include <QTreeWidget>
#include <QVBoxLayout>
#include <algorithm>
#include <stdexcept>

namespace {
class CatalogModel final : public QAbstractTableModel {
    QList<LibraryStorage::CatalogItem> items;
    QList<int> rows;
    QSet<QByteArray> hashes;
public:
    using QAbstractTableModel::QAbstractTableModel;
    int columnCount(const QModelIndex & = {}) const override { return 2; }
    int rowCount(const QModelIndex &parent = {}) const override { return parent.isValid() ? 0 : rows.size(); }
    QVariant headerData(int column, Qt::Orientation orientation, int role) const override {
        if (orientation != Qt::Horizontal || role != Qt::DisplayRole) return {};
        return column ? tr("Download") : tr("Dictionary");
    }
    QVariant data(const QModelIndex &index, int role) const override {
        if (!index.isValid() || index.row() >= rows.size()) return {};
        const int i = rows[index.row()];
        const auto &item = items[i];
        if (role == Qt::UserRole) return i;
        if (role == Qt::UserRole + 1) return hashes.contains(item.sha256);
        if (role == Qt::ToolTipRole) return item.label;
        if (role == Qt::DisplayRole) {
            if (!index.column()) return item.label;
            return hashes.contains(item.sha256) ? tr("Installed") : LibraryStorage::formatBytes(item.transferSize());
        }
        return {};
    }
    void filter(const QList<LibraryStorage::CatalogItem> &catalog, const QString &text,
                const QList<LibraryStorage::Dictionary> &installed) {
        beginResetModel();
        items = catalog;
        rows.clear();
        hashes.clear();
        for (const auto &d : installed) if (!d.sha256.isEmpty()) hashes.insert(d.sha256);
        const auto terms = text.split(QLatin1Char(' '), Qt::SkipEmptyParts);
        for (int i = 0; i < catalog.size(); ++i)
            if (std::all_of(terms.begin(), terms.end(), [&](const auto &term) {
                return catalog[i].label.contains(term, Qt::CaseInsensitive);
            })) rows.append(i);
        endResetModel();
    }
};
const QTreeWidgetItem *selectedDictionary(const QTreeWidget *tree) {
    const auto selected = tree->selectedItems();
    return selected.size() == 1 ? selected.first() : nullptr;
}
QString exceptionText(const std::exception &error) { return QString::fromUtf8(error.what()); }
QTreeWidget *dictionaryList(QWidget *parent, const QStringList &columns) {
    auto *tree = new QTreeWidget(parent);
    tree->setHeaderLabels(columns);
    tree->setRootIsDecorated(false);
    tree->setAlternatingRowColors(true);
    tree->setSelectionMode(QAbstractItemView::SingleSelection);
    tree->setUniformRowHeights(true);
    tree->header()->setSectionResizeMode(0, QHeaderView::Stretch);
    for (int i = 1; i < columns.size(); ++i) tree->header()->setSectionResizeMode(i, QHeaderView::ResizeToContents);
    return tree;
}
}

LibraryDialog::LibraryDialog(QWidget *parent, const QString &root,
                             std::unique_ptr<QNetworkAccessManager> network)
    : QDialog(parent), root_(root.isEmpty()
          ? QDir(QStandardPaths::writableLocation(QStandardPaths::AppDataLocation)).filePath(QStringLiteral("dictionaries"))
          : QDir(root).absolutePath()) {
    originalRoot_ = QFileInfo(root_).canonicalFilePath();
    if (originalRoot_.isEmpty()) originalRoot_ = root_;
    setWindowTitle(QStringLiteral("Dictionary library"));
    setObjectName(QStringLiteral("libraryDialog"));
    resize(560, 510);
    setMinimumSize(420, 340);
    if (network && (network->parent() || network->thread() != thread()))
        throw std::invalid_argument("Injected network manager must be unparented and on the dialog thread");
    if (network) {
        network->setParent(this);
        network_ = network.release();
    } else {
        network_ = new QNetworkAccessManager(this);
    }
    auto *layout = new QVBoxLayout(this);
    layout->setSpacing(10);
    auto *installedActions = new QHBoxLayout;
    chooseButton_ = new QPushButton(tr("Open folder…"), this);
    chooseButton_->setObjectName("chooseDictionaryFolder");
    chooseButton_->setToolTip(root_);
    installedSummary_ = new QLabel(this);
    installedSummary_->setWordWrap(false);
    importButton_ = new QPushButton(QStringLiteral("Import file..."), this);
    importButton_->setObjectName(QStringLiteral("importDictionary"));
    removeButton_ = new QPushButton(QStringLiteral("Remove"), this);
    removeButton_->setObjectName(QStringLiteral("removeDictionary"));
    installedActions->addWidget(installedSummary_, 1);

    installedActions->addWidget(removeButton_);
    layout->addLayout(installedActions);
    installed_ = dictionaryList(this, {QStringLiteral("On this device"), QStringLiteral("Words"), QStringLiteral("Size")});
    installed_->setColumnHidden(1, true);
    installed_->setObjectName(QStringLiteral("installedDictionaries"));
    installed_->setAccessibleName(QStringLiteral("Installed dictionaries"));
    layout->addWidget(installed_, 1);
    installed_->hide();
    installedSummary_->hide();
    removeButton_->hide();

    auto *availableActions = new QHBoxLayout;
    filter_ = new QLineEdit(this);
    filter_->setPlaceholderText(QStringLiteral("Filter available dictionaries"));
    filter_->setClearButtonEnabled(true);
    filter_->setAccessibleName(QStringLiteral("Filter available dictionaries"));
    downloadButton_ = new QPushButton(QStringLiteral("Download"), this);
    downloadButton_->setObjectName(QStringLiteral("downloadDictionary"));
    availableActions->addWidget(filter_, 1);

    layout->addLayout(availableActions);
    available_ = new QTreeView(this);
    available_->setModel(new CatalogModel(available_));
    available_->setRootIsDecorated(false);
    available_->setAlternatingRowColors(true);
    available_->setUniformRowHeights(true);
    available_->header()->setStretchLastSection(false);
    available_->header()->setSectionResizeMode(0, QHeaderView::Stretch);
    available_->header()->setSectionResizeMode(1, QHeaderView::ResizeToContents);
    available_->header()->setResizeContentsPrecision(0);
    available_->setObjectName(QStringLiteral("availableDictionaries"));
    available_->setAccessibleName(QStringLiteral("Available dictionaries"));
    layout->addWidget(available_, 1);
    availableSummary_ = new QLabel(QStringLiteral("Refresh catalogue"), this);
    availableSummary_->setObjectName(QStringLiteral("availableDictionariesSummary"));
    availableSummary_->setWordWrap(false);
    layout->addWidget(availableSummary_);

    auto *options = new QWidget(this);
    auto *sourcesRow = new QHBoxLayout(options);
    sourcesRow->setContentsMargins(0,0,0,0);
    sources_ = new QComboBox(this);
    sources_->setAccessibleName(QStringLiteral("Catalogue sources"));
    sources_->setSizeAdjustPolicy(QComboBox::AdjustToMinimumContentsLengthWithIcon);
    sources_->setMinimumContentsLength(18);
    sources_->setToolTip(QStringLiteral("HTTPS catalogues provide downloadable dictionaries."));
    QSettings settings;
    const QStringList saved = settings.value(QStringLiteral("library/catalogSources"),
        QStringList{LibraryStorage::DefaultCatalog}).toStringList();
    for (const auto &source : saved) if (LibraryStorage::isHttpsUrl(QUrl(source))) sources_->addItem(source);
    addSourceButton_ = new QPushButton(QStringLiteral("Add source..."), this);
    addSourceButton_->setObjectName(QStringLiteral("addCatalogueSource"));
    removeSourceButton_ = new QPushButton(QStringLiteral("Remove source"), this);
    refreshButton_ = new QPushButton(QStringLiteral("Refresh"), this);
    refreshButton_->setObjectName(QStringLiteral("refreshCatalogues"));
    sourcesRow->addWidget(sources_, 1);
    sourcesRow->addWidget(addSourceButton_);
    sourcesRow->addWidget(removeSourceButton_);
    sourcesRow->addWidget(importButton_);
    layout->addWidget(options);
    options->hide();

    status_ = new QLabel(this);
    status_->setObjectName(QStringLiteral("libraryStatus"));
    status_->setTextFormat(Qt::PlainText);
    status_->setWordWrap(false);
    status_->setTextInteractionFlags(Qt::TextSelectableByMouse);
    layout->addWidget(status_);
    auto *progressRow = new QHBoxLayout;
    progress_ = new QProgressBar(this);
    progress_->setObjectName(QStringLiteral("libraryProgress"));
    progress_->setTextVisible(true);
    cancelButton_ = new QPushButton(QStringLiteral("Cancel"), this);
    cancelButton_->setObjectName(QStringLiteral("cancelLibraryOperation"));
    progressRow->addWidget(progress_, 1);
    progressRow->addWidget(cancelButton_);
    layout->addLayout(progressRow);
    auto *actions = new QHBoxLayout;
    auto *more = new QPushButton(tr("More"), this);
    more->setCheckable(true);
    connect(more, &QPushButton::toggled, options, &QWidget::setVisible);
    actions->addWidget(chooseButton_);
    actions->addWidget(more);
    actions->addStretch();
    actions->addWidget(refreshButton_);
    actions->addWidget(downloadButton_);
    layout->addLayout(actions);
    filter_->setFocus();
    connect(available_, &QTreeView::doubleClicked, this, [this] {
        if (downloadButton_->isEnabled()) downloadSelected();
    });
    connect(chooseButton_, &QPushButton::clicked, this, &LibraryDialog::chooseRoot);
    connect(importButton_, &QPushButton::clicked, this, &LibraryDialog::importFile);
    connect(removeButton_, &QPushButton::clicked, this, &LibraryDialog::removeSelected);
    connect(downloadButton_, &QPushButton::clicked, this, &LibraryDialog::downloadSelected);
    connect(refreshButton_, &QPushButton::clicked, this, &LibraryDialog::refreshCatalogs);
    connect(addSourceButton_, &QPushButton::clicked, this, &LibraryDialog::addSource);
    connect(removeSourceButton_, &QPushButton::clicked, this, &LibraryDialog::removeSource);
    connect(cancelButton_, &QPushButton::clicked, this, &LibraryDialog::cancelOperation);
    connect(filter_, &QLineEdit::textChanged, this, &LibraryDialog::refreshCatalogView);
    connect(installed_, &QTreeWidget::itemSelectionChanged, this, [this] {
        removeButton_->setEnabled(!busy_ && selectedDictionary(installed_));
    });
    connect(available_->selectionModel(), &QItemSelectionModel::currentChanged, this, [this] {
        const auto item = available_->currentIndex();
        downloadButton_->setEnabled(!busy_ && item.isValid() && !item.data(Qt::UserRole + 1).toBool());
    });
    refreshInstalled([this](const QString &error) {
        finishOperation(error, !error.isEmpty());
        if (error.isEmpty() && !closeWhenDone_)
            QTimer::singleShot(0, this, &LibraryDialog::refreshCatalogs);
    });
}
LibraryDialog::~LibraryDialog() {
    cancelled_.store(true);
    if (reply_) { reply_->disconnect(this); reply_->abort(); }
    if (worker_) { worker_->disconnect(this); worker_->wait(); delete worker_; }
}
void LibraryDialog::reject() {
    if (busy_) {
        if (QMessageBox::question(this, QStringLiteral("Cancel operation?"),
                QStringLiteral("Cancel the current dictionary operation and close the library?"),
                QMessageBox::Yes | QMessageBox::No, QMessageBox::No) != QMessageBox::Yes) return;
        closeWhenDone_ = true;
        cancelOperation();
        return;
    }
    QDialog::reject();
}
void LibraryDialog::setBusy(bool busy, const QString &label) {
    busy_ = busy;
    status_->setVisible(busy);
    chooseButton_->setEnabled(!busy || catalogRefresh_);
    importButton_->setEnabled(!busy || catalogRefresh_);
    sources_->setEnabled(!busy);
    addSourceButton_->setEnabled(!busy);
    removeSourceButton_->setEnabled(!busy && sources_->count() > 0);
    refreshButton_->setEnabled(!busy && sources_->count() > 0);
    removeButton_->setEnabled(!busy && selectedDictionary(installed_));
    const auto item = available_->currentIndex();
    downloadButton_->setEnabled(!busy && item.isValid() && !item.data(Qt::UserRole + 1).toBool());
    progress_->setVisible(busy);
    cancelButton_->setVisible(busy);
    cancelButton_->setEnabled(busy);
    if (busy) {
        nativeValidationFailure_ = false;
        status_->setProperty("validationDiagnostic", QString());
        cancelled_.store(false);
        status_->setText(label);
        progress_->setRange(0, 0);
    }
}
void LibraryDialog::finishOperation(const QString &message, bool error) {
    catalogRefresh_ = false;
    setBusy(false);
    download_.reset();
    const bool nativeValidation = nativeValidationFailure_;
    nativeValidationFailure_ = false;
    if (!nativeValidation) status_->setProperty("validationDiagnostic", QString());
    status_->setVisible(error);
    status_->setText(error && !nativeValidation ? QStringLiteral("Could not finish: %1").arg(message) : message);
    if (closeWhenDone_) QDialog::reject();
}
LibraryStorage::Progress LibraryDialog::progressCallback() {
    auto timer = std::make_shared<QElapsedTimer>();
    timer->start();
    return [this, timer](const QString &label, qint64 completed, qint64 total) {
        if (timer->elapsed() < 50 && completed != total) return;
        timer->restart();
        QMetaObject::invokeMethod(this, [this, label, completed, total] {
            status_->setText(QStringLiteral("%1  %2").arg(label, LibraryStorage::formatBytes(completed)));
            if (total > 0) {
                progress_->setRange(0, 1000);
                progress_->setValue(int(std::min(1000.0, 1000.0 * completed / total)));
            } else progress_->setRange(0, 0);
        }, Qt::QueuedConnection);
    };
}
void LibraryDialog::runWorker(std::function<void()> task, std::function<void(const QString &)> finished, bool reconcileInstalled) {
    auto error = std::make_shared<QString>();
    auto validationDiagnostic = std::make_shared<QString>();
    auto unrestored = std::make_shared<bool>(false);
    const QString root = root_;
    auto *worker = QThread::create([task = std::move(task), error, validationDiagnostic, unrestored] {
        try { task(); }
        catch (const LibraryStorage::UnrestoredMutation &e) {
            *unrestored = true;
            *error = exceptionText(e);
        }
        catch (const DictApiError &e) {
            *validationDiagnostic = exceptionText(e);
            qWarning("Dictionary validation failed (status %d): %s", int(e.status()), e.what());
            *error = e.isUnsupportedPresentation()
                ? QStringLiteral("Update WikiDict to import this file")
                : e.isInvalidEntryData()
                    ? QStringLiteral("Invalid dictionary")
                    : QStringLiteral("Could not validate this dictionary.");
        }
        catch (const std::exception &e) { *error = exceptionText(e); }
        catch (...) { *error = QStringLiteral("An unexpected dictionary error occurred."); }
    });
    worker_ = worker;
    connect(worker, &QThread::finished, this, [this, worker, finished = std::move(finished), error, validationDiagnostic, unrestored, root, reconcileInstalled] {
        worker_ = nullptr;
        worker->deleteLater();
        // Publish the changed-root fact even when the normal completion reports an error.
        if (*unrestored) {
            noteRootChange(root);
            changed_ = true;
            if (reconcileInstalled) {
                // The failed mutation may have changed disk state. Reconcile once
                // off-thread, then deliver the original error; never recurse on
                // another recovery failure or finish the outer operation early.
                refreshInstalled([finished = std::move(finished), error](const QString &) { finished(*error); });
                return;
            }
        }
        nativeValidationFailure_ = !validationDiagnostic->isEmpty();
        status_->setProperty("validationDiagnostic", *validationDiagnostic);
        finished(*error);
    });
    worker->start();
}
void LibraryDialog::refreshInstalled(std::function<void(const QString &)> finished) {
    setBusy(true, QStringLiteral("Opening dictionary library"));
    // Recovery is indivisible; close waits for its existing worker to finish.
    cancelButton_->setEnabled(false);
    const QString root = root_;
    auto listed = std::make_shared<QList<LibraryStorage::Dictionary>>();
    auto recovered = std::make_shared<bool>(false);
    auto emptyRelease = std::make_shared<std::optional<LibraryStorage::EmptyRelease>>();
    runWorker([root, listed, recovered, emptyRelease] {
        *recovered = QFileInfo::exists(QDir(root).filePath(QStringLiteral(".desktop-mutation.json")));
        *listed = LibraryStorage::installed(root);
        *emptyRelease = LibraryStorage::completedEmptyRelease(root);
    }, [this, listed, recovered, emptyRelease, root, finished = std::move(finished)](const QString &error) {
        installed_->clear();
        dictionaries_ = error.isEmpty() ? *listed : QList<LibraryStorage::Dictionary>{};
        bool hasWordCounts = false;
        if (*recovered) { noteRootChange(root); changed_ = true; }
        if (error.isEmpty()) {
            qint64 total = 0;
            for (int i = 0; i < dictionaries_.size(); ++i) {
                const auto &dictionary = dictionaries_[i];
                auto *item = new QTreeWidgetItem(installed_, {dictionary.heading,
                        dictionary.words < 0 ? QStringLiteral("Unknown") : QLocale().toString(dictionary.words),
                        LibraryStorage::formatBytes(dictionary.bytes)});
                if (dictionary.words >= 0) hasWordCounts = true;
                item->setData(0, Qt::UserRole, i);
                item->setToolTip(0, dictionary.path);
                total += dictionary.bytes;
            }
            installedSummary_->setText(dictionaries_.isEmpty()
                ? (*emptyRelease ? (*emptyRelease)->summary() + QStringLiteral(" Choose another library folder to read a dictionary.")
                    : QStringLiteral("No dictionaries"))
                : QStringLiteral("%1 %2, %3").arg(dictionaries_.size())
                        .arg(dictionaries_.size() == 1 ? QStringLiteral("dictionary") : QStringLiteral("dictionaries"), LibraryStorage::formatBytes(total)));
        } else {
            installedSummary_->setText(QStringLiteral("Cannot read this dictionary folder."));
        }
        installed_->setVisible(!dictionaries_.isEmpty());
        installedSummary_->setVisible(!dictionaries_.isEmpty());
        removeButton_->setVisible(!dictionaries_.isEmpty());
        installed_->setColumnHidden(1, !hasWordCounts);
        refreshCatalogView();
        if (finished) finished(error);
        else finishOperation(error, !error.isEmpty());
    }, false);
}
void LibraryDialog::refreshCatalogView() {
    downloadButton_->setEnabled(false);
    auto *model = static_cast<CatalogModel *>(available_->model());
    model->filter(catalog_, filter_->text(), dictionaries_);
    availableSummary_->setVisible(model->rowCount() == 0 && !busy_);
    availableSummary_->setText(catalog_.isEmpty() ? tr("No downloads") : tr("No matches"));
}
void LibraryDialog::noteRootChange(const QString &root) {
    const QString canonical = QFileInfo(root).canonicalFilePath();
    if ((canonical.isEmpty() ? QDir(root).absolutePath() : canonical) == originalRoot_)
        originalRootChanged_ = true;
}
void LibraryDialog::chooseRoot() {
    stopCatalogRefresh();
    const QString folder = QFileDialog::getExistingDirectory(this, QStringLiteral("Choose dictionary folder"), root_);
    // Accepting the current folder is an explicit reload after an external update.
    if (folder.isEmpty()) return;
    root_ = folder;
    noteRootChange(root_); // Choosing the original folder explicitly reloads external changes.
    changed_ = true;
    chooseButton_->setToolTip(root_);
    status_->clear();
    refreshInstalled([this](const QString &error) {
        finishOperation(error, !error.isEmpty());
        if (error.isEmpty() && !dictionaries_.isEmpty()) accept();
        else if (error.isEmpty()) refreshCatalogs();
    });
}
void LibraryDialog::importFile() {
    stopCatalogRefresh();
    const QString file = QFileDialog::getOpenFileName(this, QStringLiteral("Import dictionary"), QString(),
        QStringLiteral("Compiled dictionaries (*.wikblb *.wikblb.xz);;All files (*)"));
    if (!file.isEmpty()) startImport(file);
}
void LibraryDialog::startImport(const QString &file, const QByteArray &hash, qint64 bytes, const QString &sourceName, bool packed) {
    stopCatalogRefresh();
    setBusy(true, QStringLiteral("Preparing dictionary"));
    auto prepared = std::make_shared<std::shared_ptr<LibraryStorage::PreparedImport>>();
    const QString root = root_;
    const auto progress = progressCallback();
    runWorker([this, root, file, hash, bytes, prepared, progress, sourceName, packed] {
        QTemporaryFile raw(QDir(root).filePath(".unpacked-XXXXXX"));
        if (packed) {
            if (!raw.open()) throw std::runtime_error("Cannot unpack dictionary");
            LibraryStorage::unpackMember(file, raw, bytes, cancelled_);
            raw.close();
        }
        *prepared = LibraryStorage::prepareImport(root, packed ? raw.fileName() : file, hash, bytes, cancelled_, progress, sourceName);
    }, [this, prepared, root](const QString &error) {
        if (!error.isEmpty()) { finishOperation(error, error != QStringLiteral("Cancelled")); return; }
        if (cancelled_.load()) { finishOperation(QStringLiteral("Cancelled")); return; }
        const auto &dictionary = (*prepared)->dictionary;
        if (LibraryStorage::containsDictionary(root, dictionary)) {
            QMessageBox confirmation(QMessageBox::Question, QStringLiteral("Replace dictionary?"),
                QStringLiteral("Replace the installed %1 dictionary?").arg(dictionary.heading),
                QMessageBox::Yes | QMessageBox::No, this);
            confirmation.setTextFormat(Qt::PlainText);
            confirmation.setDefaultButton(QMessageBox::No);
            confirmation.setEscapeButton(QMessageBox::No);
            if (confirmation.exec() != QMessageBox::Yes) {
                finishOperation(QStringLiteral("Import cancelled"));
                return;
            }
        }
        status_->setText(QStringLiteral("Finishing installation"));
        cancelButton_->setEnabled(false);
        runWorker([root, prepared] { LibraryStorage::commitImport(root, **prepared); },
            [this, prepared, root](const QString &commitError) {
                if (!commitError.isEmpty()) { finishOperation(commitError, true); return; }
                noteRootChange(root);
                changed_ = true;
                const auto &dictionary = (*prepared)->dictionary;
                const QString message = QStringLiteral("Installed %1: %2 %3.").arg(dictionary.heading,
                    QLocale().toString(dictionary.words), dictionary.words == 1 ? QStringLiteral("word") : QStringLiteral("words"));
                refreshInstalled([this, message](const QString &error) {
                    finishOperation(error.isEmpty() ? message : error, !error.isEmpty());
                });
            });
    });
}
void LibraryDialog::removeSelected() {
    const auto *item = selectedDictionary(installed_);
    if (!item) return;
    const auto dictionary = dictionaries_.at(item->data(0, Qt::UserRole).toInt());
    if (QMessageBox::question(this, QStringLiteral("Remove dictionary?"),
        QStringLiteral("Remove %1 (%2)?")
            .arg(dictionary.heading, LibraryStorage::formatBytes(dictionary.bytes)),
        QMessageBox::Yes | QMessageBox::No, QMessageBox::No) != QMessageBox::Yes) return;
    setBusy(true, QStringLiteral("Removing %1").arg(dictionary.heading));
    cancelButton_->setEnabled(false);
    const QString root = root_;
    runWorker([root, dictionary] { LibraryStorage::removeDictionary(root, dictionary); },
        [this, dictionary, root](const QString &error) {
            if (!error.isEmpty()) { finishOperation(error, true); return; }
            noteRootChange(root);
            changed_ = true;
            const QString message = QStringLiteral("Removed %1.").arg(dictionary.heading);
            refreshInstalled([this, message](const QString &error) {
                finishOperation(error.isEmpty() ? message : error, !error.isEmpty());
            });
        });
}
QNetworkReply *LibraryDialog::get(const QUrl &url, const QByteArray &range) {
    QNetworkRequest request(range.isEmpty() ? url : url.adjusted(QUrl::RemoveQuery));
    if (!range.isEmpty()) {
        request.setRawHeader("Range", "bytes=" + range);
        request.setRawHeader("Accept-Encoding", "identity");
    }
    request.setTransferTimeout(30000);
    request.setAttribute(QNetworkRequest::RedirectPolicyAttribute, QNetworkRequest::UserVerifiedRedirectPolicy);
    auto *reply = network_->get(request);
    reply_ = reply;
    connect(reply, &QNetworkReply::redirected, this, [reply](const QUrl &target) {
        if (LibraryStorage::isHttpsUrl(target)) reply->redirectAllowed();
        else { reply->setProperty("libraryFailure", QStringLiteral("A download redirected to an unsupported address.")); reply->abort(); }
    });
    return reply;
}
void LibraryDialog::refreshCatalogs() {
    if (busy_) return;
    pendingSources_.clear();
    for (int i = 0; i < sources_->count(); ++i) pendingSources_.append(sources_->itemText(i));
    catalog_.clear();
    catalogErrors_.clear();
    refreshCatalogView();
    if (pendingSources_.isEmpty()) { availableSummary_->setText(QStringLiteral("No catalogue")); return; }
    catalogRefresh_ = true;
    setBusy(true, QStringLiteral("Reading catalogues"));
    fetchNextCatalog();
}
void LibraryDialog::stopCatalogRefresh() {
    if (!catalogRefresh_) return;
    // Hand the existing serial operation slot to a local action immediately.
    // Disconnect first: abort may synchronously emit finished, and a queued
    // catalogue completion must never finish a new import or advance its list.
    pendingSources_.clear();
    if (reply_) {
        auto *reply = reply_.data();
        reply_ = nullptr;
        reply->disconnect(this);
        reply->abort();
        reply->deleteLater();
    }
    finishOperation(QStringLiteral("Refresh cancelled"));
}
void LibraryDialog::fetchNextCatalog() {
    if (!catalogRefresh_) return;
    if (cancelled_.load()) { finishOperation(QStringLiteral("Cancelled")); return; }
    if (pendingSources_.isEmpty()) {
        refreshCatalogView();
        if (catalog_.isEmpty()) availableSummary_->setText(catalogErrors_.isEmpty()
            ? QStringLiteral("No downloads")
            : QStringLiteral("Catalogue update failed"));
        finishOperation(catalogErrors_.isEmpty() ? QStringLiteral("Catalogues refreshed.") : catalogErrors_.join(QLatin1Char('\n')), !catalogErrors_.isEmpty());
        return;
    }
    const QUrl url(pendingSources_.takeFirst());
    status_->setText(QStringLiteral("Reading %1").arg(url.host()));
    auto data = std::make_shared<QByteArray>();
    auto *reply = get(url);
    connect(reply, &QNetworkReply::readyRead, this, [this, reply, data] {
        if (!catalogRefresh_ || reply_ != reply) return;
        data->append(reply->readAll());
        if (data->size() > 8 * 1024 * 1024) {
            reply->setProperty("libraryFailure", QStringLiteral("The catalogue exceeds 8 MiB."));
            reply->abort();
        }
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, data, url] {
        if (!catalogRefresh_ || reply_ != reply) return;
        data->append(reply->readAll());
        QString error = reply->property("libraryFailure").toString();
        const int httpStatus = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        if (error.isEmpty() && httpStatus == 404) {
            // Keep useful diagnostics without exposing URL credentials, paths or query values.
            qWarning().noquote() << "Catalogue request failed: host=" << url.host()
                                 << "http_status=" << httpStatus << "network_error=" << int(reply->error());
            error = QStringLiteral("Catalogue unavailable");
        }
        if (error.isEmpty() && reply->error() != QNetworkReply::NoError) error = reply->errorString();
        if (error.isEmpty()) {
            try {
                const auto entries = LibraryStorage::parseCatalog(*data);
                QSet<QUrl> seen;
                for (const auto &entry : catalog_) seen.insert(entry.url);
                for (const auto &entry : entries) if (!seen.contains(entry.url)) { catalog_.append(entry); seen.insert(entry.url); }
            } catch (const std::exception &e) { error = exceptionText(e); }
        }
        if (!error.isEmpty() && !cancelled_.load()) catalogErrors_.append(QStringLiteral("%1: %2").arg(url.host(), error));
        reply_ = nullptr;
        reply->deleteLater();
        fetchNextCatalog();
    });
}
void LibraryDialog::downloadSelected() {
    const auto selected = available_->currentIndex();
    if (!selected.isValid() || busy_ || selected.data(Qt::UserRole + 1).toBool()) return;
    const auto item = catalog_.at(selected.data(Qt::UserRole).toInt());
    if (!QDir().mkpath(root_)) { finishOperation(QStringLiteral("Cannot create the dictionary folder."), true); return; }
    const QStorageInfo storage(root_);
    qint64 limit = LibraryStorage::MaxDownloadBytes;
    if (storage.isValid() && storage.bytesAvailable() >= 0) limit = std::min(limit, storage.bytesAvailable() - LibraryStorage::SpaceReserve);
    if (limit <= 0 || (item.bytes >= 0 && item.bytes > (limit - item.packed) / 2)) {
        finishOperation(QStringLiteral("Not enough space"), true);
        return;
    }
    download_ = std::make_unique<QTemporaryFile>(QDir(root_).filePath(QStringLiteral(".download-XXXXXX")));
    if (!download_->open()) { finishOperation(QStringLiteral("Cannot create download file"), true); return; }
    setBusy(true, QStringLiteral("Downloading %1").arg(item.label));
    auto received = std::make_shared<qint64>(0);
    const auto range = item.packed ? QByteArray::number(item.offset) + "-" + QByteArray::number(item.offset + item.packed - 1) : QByteArray();
    auto *reply = get(item.url, range);
    reply->setReadBufferSize(512*1024);
    auto read = [this, reply, received, limit, item, range] {
        if (item.packed && (reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt() != 206 ||
                !reply->rawHeader("Content-Range").startsWith("bytes " + range + "/"))) {
            reply->setProperty("libraryFailure", tr("Server ignored dictionary range"));
            reply->abort();
            return;
        }
        const QByteArray bytes = reply->readAll();
        *received += bytes.size();
        if (*received > limit / 2 || (item.transferSize() > 0 && *received > item.transferSize())) {
            reply->setProperty("libraryFailure", QStringLiteral("Download too large"));
            reply->abort();
            return;
        }
        if (download_->write(bytes) != bytes.size()) {
            reply->setProperty("libraryFailure", QStringLiteral("Cannot save the download: %1").arg(download_->errorString()));
            reply->abort();
        }
    };
    connect(reply, &QNetworkReply::readyRead, this, read);
    auto *motion = new QPropertyAnimation(progress_, "value", reply);
    motion->setDuration(130);
    connect(reply, &QNetworkReply::downloadProgress, this, [this, item, motion](qint64 bytes, qint64 total) {
        if (item.transferSize() > 0) total = item.transferSize();
        status_->setText(QStringLiteral("Downloading %1  %2").arg(item.label, LibraryStorage::formatBytes(bytes)));
        if (total > 0) {
            progress_->setRange(0, 1000);
            motion->stop();
            motion->setStartValue(std::max(0, progress_->value()));
            motion->setEndValue(int(std::min(1000.0, 1000.0 * bytes / total)));
            motion->start();
        }
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, received, item, read] {
        if (reply->error() == QNetworkReply::NoError) read();
        QString error = reply->property("libraryFailure").toString();
        if (error.isEmpty() && reply->error() != QNetworkReply::NoError) error = reply->errorString();
        reply_ = nullptr;
        reply->deleteLater();
        if (cancelled_.load()) { finishOperation(QStringLiteral("Cancelled")); return; }
        if (!error.isEmpty()) { finishOperation(error, true); return; }
        if (item.transferSize() > 0 && *received != item.transferSize()) { finishOperation(QStringLiteral("The download is incomplete. Please try again."), true); return; }
        download_->close();
        startImport(download_->fileName(), item.sha256, item.bytes, QFileInfo(item.url.path()).fileName(), item.packed != 0);
    });
}
void LibraryDialog::cancelOperation() {
    cancelled_.store(true);
    cancelButton_->setEnabled(false);
    status_->setText(QStringLiteral("Cancelling"));
    if (reply_) reply_->abort();
}
void LibraryDialog::saveSources() {
    QStringList sources;
    for (int i = 0; i < sources_->count(); ++i) sources.append(sources_->itemText(i));
    QSettings().setValue(QStringLiteral("library/catalogSources"), sources);
    setBusy(false);
}
void LibraryDialog::addSource() {
    bool ok = false;
    const QString text = QInputDialog::getText(this, QStringLiteral("Add catalogue source"),
        QStringLiteral("HTTPS catalogue URL"), QLineEdit::Normal, QString(), &ok).trimmed();
    if (!ok || text.isEmpty()) return;
    const QUrl url(text, QUrl::StrictMode);
    if (!LibraryStorage::isHttpsUrl(url)) { finishOperation(QStringLiteral("Enter an HTTPS URL without credentials or a fragment."), true); return; }
    const QString normalized = url.toString();
    if (sources_->findText(normalized) < 0) sources_->addItem(normalized);
    sources_->setCurrentText(normalized);
    saveSources();
    refreshCatalogs();
}
void LibraryDialog::removeSource() {
    if (sources_->currentIndex() < 0) return;
    sources_->removeItem(sources_->currentIndex());
    saveSources();
    refreshCatalogs();
}
