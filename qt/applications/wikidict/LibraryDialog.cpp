#include "LibraryDialog.hpp"
#include "DictApi.hpp"

#include <smallthingz/widgets.hpp>
#include <QAction>
#include <QMenu>
#include <QShortcut>
#include <QAbstractTableModel>
#include <QCheckBox>
#include <QCryptographicHash>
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
#include <QSaveFile>
#include <QSet>
#include <QStandardPaths>
#include <QStorageInfo>
#include <QTemporaryDir>
#include <QTemporaryFile>
#include <QThread>
#include <QTimer>
#include <QTreeWidget>
#include <QVBoxLayout>
#include <algorithm>
#include <stdexcept>

namespace {
QString mapCache(const LibraryStorage::SectionPart &part) {
    const auto dir = QStandardPaths::writableLocation(QStandardPaths::CacheLocation);
    if (dir.isEmpty() || !QDir().mkpath(dir)) return {};
    return QDir(dir).filePath(QString::fromLatin1(part.hash.toHex()) + ".map");
}
bool stageMap(const LibraryStorage::SectionPart &part, const QString &path) {
    const auto cache = mapCache(part);
    QFile staged(path);
    if (staged.exists()) staged.remove();
    if (cache.isEmpty() || QFileInfo(cache).size() != part.size || !QFile::copy(cache, path)) return false;
    QCryptographicHash sha(QCryptographicHash::Sha256);
    if (staged.open(QIODevice::ReadOnly) && sha.addData(&staged) && sha.result() == part.hash) return true;
    staged.remove();
    return false;
}
void saveMap(const LibraryStorage::SectionPart &part, const QString &path) {
    const auto cache = mapCache(part);
    if (cache.isEmpty()) return;
    QSaveFile target(cache);
    QFile source(path);
    if (!source.open(QIODevice::ReadOnly) || !target.open(QIODevice::WriteOnly)) return;
    while (!source.atEnd()) {
        const auto chunk = source.read(256 * 1024);
        if (chunk.isEmpty() || target.write(chunk) != chunk.size()) return;
    }
    if (target.pos() == part.size) target.commit();
}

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
        for (const auto &d : installed) {
            if (!d.sha256.isEmpty()) hashes.insert(d.sha256);
            if (!d.catalogueHash.isEmpty()) hashes.insert(d.catalogueHash);
        }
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
    auto icon = [this](const char *name, QStyle::StandardPixmap fallback) {
        return smallthingz::systemIcon(*this, QString::fromLatin1(name), fallback);
    };
    auto button = [this](const QString &label, const QIcon &glyph) {
        auto *action = new QPushButton(glyph, {}, this);
        action->setToolTip(label);
        action->setAccessibleName(label);
        action->setIconSize(QSize(18,18));
        action->setAutoDefault(false);
        return action;
    };
    installedSummary_ = new QLabel(this);
    installedSummary_->setWordWrap(false);
    removeButton_ = button(tr("Remove"), icon("edit-delete", QStyle::SP_TrashIcon));
    removeButton_->setObjectName(QStringLiteral("removeDictionary"));
    installedActions->addWidget(installedSummary_, 1);

    sectionsButton_ = button(tr("Manage sections"), icon("document-properties", QStyle::SP_FileDialogDetailedView));
    sectionsButton_->setObjectName("manageSections");
    sectionsButton_->hide();
    installedActions->addWidget(sectionsButton_);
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

    filter_ = new QLineEdit(this);
    filter_->setInputMethodHints(Qt::ImhNoPredictiveText);
    filter_->setPlaceholderText(tr("Search dictionaries"));
    filter_->setAccessibleName(filter_->placeholderText());
    filter_->setClearButtonEnabled(true);
    filter_->hide();
    layout->addWidget(filter_);
    downloadButton_ = button(tr("Download"), icon("download", QStyle::SP_DialogSaveButton));
    downloadButton_->setObjectName(QStringLiteral("downloadDictionary"));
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

    for (const auto &url : QSettings().value("library/customCatalogues").toStringList()) {
        if (url != LibraryStorage::DefaultCatalog && LibraryStorage::isHttpsUrl(QUrl(url))) sources_.append(url);
    }
    refreshButton_ = button(tr("Refresh"), icon("view-refresh", QStyle::SP_BrowserReload));
    refreshButton_->setObjectName(QStringLiteral("refreshCatalogues"));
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
    cancelButton_ = button(tr("Cancel"), icon("process-stop", QStyle::SP_DialogCancelButton));
    cancelButton_->setObjectName(QStringLiteral("cancelLibraryOperation"));
    progressRow->addWidget(progress_, 1);
    progressRow->addWidget(cancelButton_);
    layout->addLayout(progressRow);
    auto *actions = new QHBoxLayout;
    auto *search = button(tr("Search"), icon("edit-find", QStyle::SP_FileDialogContentsView));
    search->setObjectName("searchDictionaries");
    search->setCheckable(true);
    connect(search, &QPushButton::toggled, this, [this](bool visible) {
        filter_->setVisible(visible);
        if (visible) filter_->setFocus();
        else filter_->clear();
    });
    auto *find = new QShortcut(QKeySequence::Find, this);
    connect(find, &QShortcut::activated, this, [this, search] {
        search->setChecked(true);
        filter_->setFocus();
        filter_->selectAll();
    });
    auto *more = button(tr("More"), icon("view-more-symbolic", QStyle::SP_FileDialogDetailedView));
    auto *menu = new QMenu(more);
    more->setMenu(menu);
    chooseButton_ = menu->addAction(icon("folder-open", QStyle::SP_DirOpenIcon), tr("Open folder…"), this, &LibraryDialog::chooseRoot);
    chooseButton_->setObjectName("chooseDictionaryFolder");
    chooseButton_->setToolTip(root_);
    importButton_ = menu->addAction(icon("document-open", QStyle::SP_FileIcon), tr("Import file…"), this, &LibraryDialog::importFile);
    importButton_->setObjectName("importDictionary");
    menu->addSeparator();
    addSourceButton_ = menu->addAction(icon("list-add", QStyle::SP_FileDialogNewFolder), tr("Add catalogue…"), this, &LibraryDialog::addSource);
    addSourceButton_->setObjectName("addCatalogueSource");
    removeSourceButton_ = menu->addAction(icon("list-remove", QStyle::SP_TrashIcon), tr("Remove catalogue…"), this, &LibraryDialog::removeSource);
    actions->addWidget(search);
    actions->addWidget(more);
    actions->addStretch();
    actions->addWidget(refreshButton_);
    actions->addWidget(downloadButton_);
    layout->addLayout(actions);
    search->setFocus();
    connect(available_, &QTreeView::doubleClicked, this, [this] {
        if (downloadButton_->isEnabled()) downloadSelected();
    });
    connect(sectionsButton_, &QPushButton::clicked, this, &LibraryDialog::manageSections);
    connect(installed_, &QTreeWidget::itemDoubleClicked, this, &LibraryDialog::manageSections);
    connect(removeButton_, &QPushButton::clicked, this, &LibraryDialog::removeSelected);
    connect(downloadButton_, &QPushButton::clicked, this, &LibraryDialog::downloadSelected);
    connect(refreshButton_, &QPushButton::clicked, this, &LibraryDialog::refreshCatalogs);
    connect(cancelButton_, &QPushButton::clicked, this, &LibraryDialog::cancelOperation);
    connect(filter_, &QLineEdit::textChanged, this, &LibraryDialog::refreshCatalogView);
    connect(installed_, &QTreeWidget::itemSelectionChanged, this, [this] {
        const auto *item = selectedDictionary(installed_);
        removeButton_->setEnabled(!busy_ && item);
        sectionsButton_->setEnabled((!busy_ || catalogRefresh_) && item && item->data(0, Qt::UserRole + 1).toBool());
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
    if (updatesReply_) { updatesReply_->disconnect(this); updatesReply_->abort(); }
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
    addSourceButton_->setEnabled(!busy);
    removeSourceButton_->setVisible(!sources_.isEmpty());
    removeSourceButton_->setEnabled(!busy);
    refreshButton_->setEnabled(!busy);
    const auto *installed = selectedDictionary(installed_);
    removeButton_->setEnabled(!busy && installed);
    sectionsButton_->setEnabled((!busy || catalogRefresh_) && installed && installed->data(0, Qt::UserRole + 1).toBool());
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
    editing_.reset();
    selection_ = {};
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
                item->setData(0, Qt::UserRole + 1, dictionary.kind == "language");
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
        sectionsButton_->setVisible(!dictionaries_.isEmpty());
        if (!dictionaries_.isEmpty()) installed_->setCurrentItem(installed_->topLevelItem(0));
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
void LibraryDialog::startImport(const QString &file, const QByteArray &hash, qint64 bytes, const QString &sourceName, bool packed, bool sections) {
    stopCatalogRefresh();
    setBusy(true, QStringLiteral("Preparing dictionary"));
    auto prepared = std::make_shared<std::shared_ptr<LibraryStorage::PreparedImport>>();
    const QString root = root_;
    const auto progress = progressCallback();
    runWorker([this, root, file, hash, bytes, prepared, progress, sourceName, packed, sections] {
        if (sections) {
            *prepared = LibraryStorage::prepareSections(root, file, hash, cancelled_, progress, sourceName, selection_, editing_);
            return;
        }
        QTemporaryFile raw(QDir(root).filePath(".unpacked-XXXXXX"));
        if (packed) {
            if (!raw.open()) throw std::runtime_error("Cannot unpack dictionary");
            LibraryStorage::unpackMember(file, raw, bytes, cancelled_);
            raw.close();
        }
        *prepared = LibraryStorage::prepareImport(root, packed ? raw.fileName() : file, hash, bytes, cancelled_, progress, sourceName);
        if (selection_.mask >= 0) {
            (*prepared)->dictionary.catalogueHash = hash;
            (*prepared)->dictionary.sections = selection_;
        }
    }, [this, prepared, root](const QString &error) {
        if (!error.isEmpty()) { finishOperation(error, error != QStringLiteral("Cancelled")); return; }
        if (cancelled_.load()) { finishOperation(QStringLiteral("Cancelled")); return; }
        const auto &dictionary = (*prepared)->dictionary;
        if (!(*prepared)->replacing && LibraryStorage::containsDictionary(root, dictionary)) {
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
                if (dictionaries_.isEmpty()) {
                    finishOperation({});
                    if (!closeWhenDone_) accept();
                } else refreshInstalled();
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
    connect(reply, &QNetworkReply::redirected, this, [reply](const QUrl &target) {
        if (LibraryStorage::isHttpsUrl(target)) reply->redirectAllowed();
        else { reply->setProperty("libraryFailure", QStringLiteral("A download redirected to an unsupported address.")); reply->abort(); }
    });
    return reply;
}
void LibraryDialog::refreshUpdates(bool force) {
    if (updatesReply_) return;
    const auto cache = QStandardPaths::writableLocation(QStandardPaths::CacheLocation);
    const auto file = QDir(cache).filePath(QUrl(LibraryStorage::Release).path().section('/', -2, -2) + "-updates-v1.list");
    if (updates_.isEmpty() && !cache.isEmpty()) {
        QFile saved(file);
        if (saved.open(QIODevice::ReadOnly) && saved.size() <= LibraryStorage::CatalogLimit)
            updates_ = saved.readAll();
    }
    const auto key = QStringLiteral("library/updates/") + QFileInfo(file).fileName();
    if (!force && !updates_.isEmpty() &&
        QCryptographicHash::hash(updates_, QCryptographicHash::Sha256) == QSettings().value(key).toByteArray()) return;
    // Independent of the primary catalogue. Missing patch data must never disable normal downloads.
    auto *reply = get(QUrl(LibraryStorage::UpdateIndex));
    updatesReply_ = reply;
    auto data = std::make_shared<QByteArray>();
    connect(reply, &QNetworkReply::readyRead, this, [reply, data] {
        data->append(reply->readAll());
        if (data->size() > LibraryStorage::CatalogLimit) reply->abort();
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, data, cache, file, key] {
        updatesReply_ = nullptr;
        reply->deleteLater();
        if (reply->error() != QNetworkReply::NoError || reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt() != 200) return;
        data->append(reply->readAll());
        if (data->size() > LibraryStorage::CatalogLimit || !data->startsWith(LibraryStorage::UpdateHeader) || *data == updates_) return;
        updates_ = std::move(*data);
        if (cache.isEmpty() || !QDir().mkpath(cache)) return;
        QSaveFile saved(file);
        if (saved.open(QIODevice::WriteOnly) && saved.write(updates_) == updates_.size() && saved.commit())
            QSettings().setValue(key, QCryptographicHash::hash(updates_, QCryptographicHash::Sha256));
    });
}

void LibraryDialog::refreshCatalogs() {
    if (busy_) return;
    pendingSources_ = sources_;
    pendingSources_.prepend(LibraryStorage::DefaultCatalog);
    catalog_.clear();
    catalogErrors_.clear();
    refreshCatalogView();
    catalogRefresh_ = true;
    setBusy(true, QStringLiteral("Reading catalogues"));
    fetchNextCatalog();
    refreshUpdates();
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
    reply_ = reply;
    connect(reply, &QNetworkReply::readyRead, this, [this, reply, data] {
        if (!catalogRefresh_ || reply_ != reply) return;
        data->append(reply->readAll());
        if (data->size() > LibraryStorage::CatalogLimit) {
            reply->setProperty("libraryFailure", QStringLiteral("The catalogue exceeds 12 MiB."));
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
                for (auto entry : entries) if (!seen.contains(entry.url)) {
                    if (url != QUrl(LibraryStorage::DefaultCatalog)) entry.sectionHash.clear();
                    seen.insert(entry.url);
                    catalog_.append(std::move(entry));
                }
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
    if (!startDownload(item.label)) return;
    if (item.sectionHash.isEmpty()) return downloadFull(item);
    fetchSectionIndex(item);
}

bool LibraryDialog::startDownload(const QString &label) {
    if (!QDir().mkpath(root_)) { finishOperation(tr("Cannot create dictionary folder"), true); return false; }
    download_ = std::make_unique<QTemporaryDir>(QDir(root_).filePath(".download-XXXXXX"));
    if (!download_->isValid()) { finishOperation(tr("Cannot create download folder"), true); return false; }
    setBusy(true, label);
    return true;
}

void LibraryDialog::manageSections() {
    if (!sectionsButton_->isEnabled()) return;
    stopCatalogRefresh();
    const auto *row = selectedDictionary(installed_);
    if (!row || !startDownload(tr("Checking sections"))) return;
    editing_ = dictionaries_.at(row->data(0, Qt::UserRole).toInt());
    runWorker([this, progress = progressCallback()] {
        LibraryStorage::inspectSections(*editing_, download_->path(), cancelled_, progress);
    }, [this](const QString &error) {
        if (!error.isEmpty() || cancelled_.load()) return finishOperation(error, !cancelled_.load());
        LibraryStorage::CatalogItem item;
        item.sha256 = editing_->catalogueHash;
        for (const auto &candidate : std::as_const(catalog_))
            if (candidate.sha256 == item.sha256 && !candidate.sectionHash.isEmpty()) {
                item = candidate;
                break;
            }
        item.label = editing_->heading;
        const auto &header = editing_->sections.header;
        const bool verified = !item.sectionHash.isEmpty() &&
            QCryptographicHash::hash(header, QCryptographicHash::Sha256).toHex() == item.sectionHash;
        if (!verified && !item.sectionHash.isEmpty() && !editing_->sections.mask) return fetchSectionIndex(item);
        selectSections(item, verified ? header : QByteArray());
    });
}

void LibraryDialog::fetchSectionIndex(const LibraryStorage::CatalogItem &item) {
    fetchFile(item.sectionUrl(), "index", {0, item.sectionOffset, LibraryStorage::SectionHeaderBytes, {}},
              0, 0, [this, item](const QString &path) {
        QFile file(path);
        if (!file.open(QIODevice::ReadOnly)) return finishOperation(file.errorString(), true);
        const auto header = file.readAll();
        file.close();
        selectSections(item, header);
    });
}

void LibraryDialog::selectSections(const LibraryStorage::CatalogItem &item, const QByteArray &header) {
    QList<LibraryStorage::SectionPart> parts;
    const int oldMask = editing_ ? editing_->sections.mask : 0;
    if (header.isEmpty() && editing_) {
        parts.append({0, 0, 0, {}});
        for (int tag = 3; tag <= 15; ++tag)
            if (oldMask & (1 << tag)) parts.append({tag, 0, 0, {}});
        selection_.header = editing_->sections.header;
    } else {
        try { parts = LibraryStorage::parseSections(item, header); }
        catch (const std::exception &e) { return finishOperation(exceptionText(e), true); }
        selection_.header = header;
    }
    auto patches = LibraryStorage::sectionUpdates(updates_, item.sha256);
    constexpr int Other = 1 << 16;
    if (patches.other.size || (oldMask & Other)) parts.append(patches.other);
    if (parts.size() == 1 && !updatesReply_ && (!editing_ || item.sectionHash.isEmpty() || patches.map.size)) {
        if (editing_) return finishOperation(tr("No optional sections available"), true);
        selection_.mask = 0;
        return downloadFull(item);
    }

    QDialog dialog(this);
    dialog.setWindowTitle(item.label);
    auto *layout = new QVBoxLayout(&dialog);
    const QStringList titles = {tr("Examples"), tr("Etymology"), tr("Pronunciation"), tr("Headword forms"),
        tr("Synonyms"), tr("Antonyms"), tr("Usage notes"), tr("Related terms"), tr("Derived terms"),
        tr("Translations"), tr("Inflected forms"), tr("References"), tr("Links"), tr("Other")};
    auto *all = new QCheckBox(tr("All sections"), &dialog);
    layout->addWidget(all);
    auto *list = dictionaryList(&dialog, {tr("Section"), tr("Size")});
    list->setSelectionMode(QAbstractItemView::NoSelection);
    list->header()->setStretchLastSection(false);
    list->setMinimumSize(320, 200);
    list->setColumnHidden(1, header.isEmpty());
    layout->addWidget(list);
    auto appendRow = [&](const LibraryStorage::SectionPart &part, bool checked) {
        auto *row = new QTreeWidgetItem(list, {part.tag ? titles.at(part.tag - 3) : tr("Definitions"),
                                              editing_ && checked ? tr("Installed") : LibraryStorage::formatBytes(part.size)});
        row->setCheckState(0, checked ? Qt::Checked : Qt::Unchecked);
        if (!part.tag) row->setFlags(Qt::NoItemFlags);
    };
    for (const auto &part : std::as_const(parts))
        appendRow(part, !editing_ || !part.tag || (oldMask & (1 << part.tag)));
    dialog.resize(360, std::min(510, 145 + int(parts.size()) * list->sizeHintForRow(0)));
    auto *actions = new QHBoxLayout;
    auto *size = new QLabel(&dialog);
    actions->addWidget(size, 1);
    auto *cancel = new smallthingz::IconButton(tr("Cancel"), "dialog-cancel", QStyle::SP_DialogCancelButton, &dialog);
    auto *download = editing_
        ? new smallthingz::IconButton(tr("Apply"), "dialog-ok-apply", QStyle::SP_DialogApplyButton, &dialog)
        : new smallthingz::IconButton(tr("Download"), "download", QStyle::SP_DialogSaveButton, &dialog);
    if (editing_ && header.isEmpty() && !item.sectionHash.isEmpty() && editing_->sha256 != item.sha256) {
        auto *fetch = new smallthingz::IconButton(tr("Get available sections"), "download", QStyle::SP_DialogSaveButton, &dialog);
        actions->addWidget(fetch);
        connect(fetch, &QToolButton::clicked, &dialog, [&dialog] { dialog.done(2); });
    }
    auto *retry = new smallthingz::IconButton(tr("Retry updates"), "view-refresh", QStyle::SP_BrowserReload, &dialog);
    actions->addWidget(retry);
    actions->addWidget(cancel);
    actions->addWidget(download);
    layout->addLayout(actions);
    connect(cancel, &QToolButton::clicked, &dialog, &QDialog::reject);
    connect(download, &QToolButton::clicked, &dialog, &QDialog::accept);
    QList<LibraryStorage::SectionPart> selected;
    qint64 bytes = 0;
    bool useFull = false, haveMap = false;
    QByteArray checkedMap;
    auto update = [&] {
        selection_.mask = 0;
        int count = 1;
        for (int i = 1; i < parts.size(); ++i) {
            if (list->topLevelItem(i)->checkState(0) != Qt::Checked) continue;
            selection_.mask |= 1 << parts[i].tag;
            ++count;
        }
        const bool full = count == parts.size();
        all->setChecked(full);
        const int added = selection_.mask & ~oldMask;
        const bool needMap = editing_ && (added & 0xfff8);
        const bool missing = needMap && !patches.map.size;
        retry->setVisible(!item.sectionHash.isEmpty() && !patches.map.size && !updatesReply_);
        download->setEnabled(!missing && (!editing_ || oldMask != selection_.mask));
        selected.clear();
        if (needMap && !missing && checkedMap != patches.map.hash) {
            checkedMap = patches.map.hash;
            haveMap = stageMap(patches.map, download_->filePath("map"));
        }
        if (needMap && !haveMap) selected.append(patches.map);
        for (const auto &part : std::as_const(parts)) {
            if (part.tag ? added & (1 << part.tag) : !editing_) selected.append(part);
        }
        if (editing_ && (added & (1 << 4)) && (oldMask & selection_.mask & (1 << 15)) && patches.links.size)
            selected.append(patches.links);
        useFull = !editing_ && !(selection_.mask & Other) && count == parts.size() - (parts.last().tag == 16);
        bytes = 0;
        for (const auto &part : std::as_const(selected)) bytes += part.size;
        if (missing) size->setText(updatesReply_ ? tr("Checking updates") : tr("Retry updates"));
        else if (editing_ && !bytes) size->setText(tr("No download"));
        else size->setText(LibraryStorage::formatBytes(useFull ? item.transferSize() : bytes));
    };
    auto watchUpdates = [&] {
        if (!updatesReply_) return;
        connect(updatesReply_, &QNetworkReply::finished, &dialog, [&] {
            patches = LibraryStorage::sectionUpdates(updates_, item.sha256);
            const QSignalBlocker block(list);
            if (patches.other.size && parts.last().tag != 16) {
                parts.append(patches.other);
                appendRow(patches.other, !editing_ && all->isChecked());
            } else if (parts.last().tag == 16 && !(oldMask & Other) && patches.other.size) {
                parts.last() = patches.other;
                list->topLevelItem(parts.size() - 1)->setText(1, LibraryStorage::formatBytes(patches.other.size));
            }
            update();
        });
    };
    watchUpdates();
    connect(retry, &QToolButton::clicked, &dialog, [&] {
        refreshUpdates(true);
        watchUpdates();
        update();
    });
    connect(list, &QTreeWidget::itemChanged, &dialog, update);
    connect(all, &QCheckBox::clicked, &dialog, [&](bool checked) {
        const QSignalBlocker block(list);
        for (int i = 1; i < parts.size(); ++i)
            list->topLevelItem(i)->setCheckState(0, checked ? Qt::Checked : Qt::Unchecked);
        update();
    });
    update();
    const auto action = dialog.exec();
    if (action == 2) return fetchSectionIndex(item);
    if (!action || (editing_ && oldMask == selection_.mask)) return finishOperation({});
    if (!download->isEnabled()) return finishOperation(tr("Retry updates"), true);
    if (useFull) return downloadFull(item);
    // Distinguish an edition with links but no etymology text from a skipped etymology stream.
    if ((!editing_ || (selection_.mask & ~oldMask & 0xfff8)) && (selection_.mask & (1 << 15)) &&
        std::none_of(parts.begin(), parts.end(), [](const auto &part) { return part.tag == 4; })) {
        QFile empty(download_->filePath("4"));
        if (!empty.open(QIODevice::WriteOnly | QIODevice::NewOnly)) return finishOperation(empty.errorString(), true);
    }
    downloadNext(item, selected, 0, bytes);
}

void LibraryDialog::downloadNext(const LibraryStorage::CatalogItem &item, QList<LibraryStorage::SectionPart> parts,
                                 qint64 received, qint64 total) {
    if (parts.isEmpty()) {
        startImport(download_->path(), item.sha256, -1, item.url.fileName(), false, true);
        return;
    }
    const auto part = parts.takeFirst();
    const auto url = part.tag < 0 || part.tag >= 16 ? LibraryStorage::UpdateData : item.sectionUrl();
    fetchFile(url, part.tag < 0 ? QStringLiteral("map") : QString::number(part.tag), part, received, total,
              [this, item, parts, received, total, part](const QString &file) {
        if (part.tag < 0) saveMap(part, file);
        downloadNext(item, parts, received + part.size, total);
    });
}

void LibraryDialog::downloadFull(const LibraryStorage::CatalogItem &item) {
    const QStorageInfo storage(root_);
    const qint64 overhead = item.url.path().endsWith(".zip") ? item.packed : 0;
    if (storage.isValid() && storage.bytesAvailable() >= 0 &&
        storage.bytesAvailable() - LibraryStorage::SpaceReserve < item.bytes * 2 + overhead)
        return finishOperation(tr("Not enough space"), true);
    fetchFile(item.url, "download", {0, item.packed ? item.offset : -1, item.transferSize(), {}},
              0, item.transferSize(), [this, item](const QString &path) {
        startImport(path, item.sha256, item.bytes, item.url.fileName(), item.packed && item.url.path().endsWith(".zip"));
    });
}

void LibraryDialog::fetchFile(const QUrl &url, const QString &name, const LibraryStorage::SectionPart &part,
                              qint64 base, qint64 total, std::function<void(const QString &)> done) {
    const QStorageInfo storage(root_);
    qint64 limit = LibraryStorage::MaxDownloadBytes;
    if (storage.isValid() && storage.bytesAvailable() >= 0)
        limit = std::min(limit, storage.bytesAvailable() - LibraryStorage::SpaceReserve);
    if (part.size < 0) limit /= 2;
    if (limit <= 0 || total - base > limit) return finishOperation(tr("Not enough space"), true);
    auto file = std::make_shared<QFile>(download_->filePath(name));
    if (!file->open(QIODevice::WriteOnly | QIODevice::NewOnly)) return finishOperation(file->errorString(), true);
    const auto range = part.offset >= 0 ? QByteArray::number(part.offset) + "-" + QByteArray::number(part.offset + part.size - 1) : QByteArray();
    auto *reply = get(url, range);
    reply_ = reply;
    reply->setReadBufferSize(512*1024);
    auto hash = std::make_shared<QCryptographicHash>(QCryptographicHash::Sha256);
    auto read = [this, reply, file, hash, limit, part, range] {
        if (!range.isEmpty() && (reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt() != 206 ||
                !reply->rawHeader("Content-Range").startsWith("bytes " + range + "/"))) {
            reply->setProperty("libraryFailure", tr("Server ignored dictionary range"));
            reply->abort();
            return;
        }
        const QByteArray bytes = reply->readAll();
        const auto received = file->pos() + bytes.size();
        if (received > limit || (part.size > 0 && received > part.size)) {
            reply->setProperty("libraryFailure", tr("Download too large"));
            reply->abort();
            return;
        }
        if (!part.hash.isEmpty()) hash->addData(bytes);
        if (file->write(bytes) != bytes.size()) {
            reply->setProperty("libraryFailure", file->errorString());
            reply->abort();
        }
    };
    connect(reply, &QNetworkReply::readyRead, this, read);
    auto *motion = new QPropertyAnimation(progress_, "value", reply);
    motion->setDuration(130);
    connect(reply, &QNetworkReply::downloadProgress, this, [this, total, base, motion](qint64 bytes, qint64 expected) {
        if (!total) return;
        if (total > 0) expected = total;
        bytes += base;
        status_->setText(tr("Downloading %1").arg(LibraryStorage::formatBytes(bytes)));
        if (expected > 0) {
            progress_->setRange(0, 1000);
            motion->stop();
            motion->setStartValue(std::max(0, progress_->value()));
            motion->setEndValue(int(std::min(1000.0, 1000.0 * bytes / expected)));
            motion->start();
        }
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, file, hash, part, read, done] {
        if (reply->error() == QNetworkReply::NoError) read();
        QString error = reply->property("libraryFailure").toString();
        if (error.isEmpty() && reply->error() != QNetworkReply::NoError) error = reply->errorString();
        reply_ = nullptr;
        reply->deleteLater();
        file->close();
        if (cancelled_.load()) return finishOperation(tr("Cancelled"));
        if (!error.isEmpty()) return finishOperation(error, true);
        if (file->error() != QFileDevice::NoError || (part.size > 0 && file->size() != part.size))
            return finishOperation(tr("Incomplete download"), true);
        if (!part.hash.isEmpty() && hash->result() != part.hash)
            return finishOperation(tr("Section checksum mismatch"), true);
        done(file->fileName());
    });
}
void LibraryDialog::cancelOperation() {
    cancelled_.store(true);
    cancelButton_->setEnabled(false);
    status_->setText(QStringLiteral("Cancelling"));
    if (reply_) reply_->abort();
}
void LibraryDialog::saveSources() {
    QSettings().setValue("library/customCatalogues", sources_);
    setBusy(false);
}
void LibraryDialog::addSource() {
    bool ok = false;
    const QString text = QInputDialog::getText(this, QStringLiteral("Add catalogue source"),
        QStringLiteral("HTTPS catalogue URL"), QLineEdit::Normal, QString(), &ok, Qt::WindowFlags(), Qt::ImhUrlCharactersOnly | Qt::ImhNoPredictiveText).trimmed();
    if (!ok || text.isEmpty()) return;
    const QUrl url(text, QUrl::StrictMode);
    if (!LibraryStorage::isHttpsUrl(url)) { finishOperation(QStringLiteral("Enter an HTTPS URL without credentials or a fragment."), true); return; }
    const QString normalized = url.toString();
    if (normalized == LibraryStorage::DefaultCatalog || sources_.contains(normalized)) return;
    sources_.append(normalized);
    saveSources();
    refreshCatalogs();
}
void LibraryDialog::removeSource() {
    const auto selected = QInputDialog::getItem(this, tr("Remove catalogue"), tr("Catalogue"), sources_, 0, false);
    if (!sources_.removeOne(selected)) return;
    saveSources();
    refreshCatalogs();
}
