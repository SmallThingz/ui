#pragma once

#include "LibraryStore.hpp"
#include <QDialog>
#include <QNetworkAccessManager>
#include <QPointer>
#include <atomic>
#include <functional>
#include <memory>

class QAction;
class QLabel;
class QLineEdit;
class QNetworkReply;
class QProgressBar;
class QPushButton;
class QTemporaryDir;
class QThread;
class QTreeWidget;
class QTreeView;

class LibraryDialog final : public QDialog {
public:
    // Consumes an unparented manager on the dialog thread; QObject owns it after adoption.
    LibraryDialog(QWidget *parent, const QString &root,
                  std::unique_ptr<QNetworkAccessManager> network = {});
    ~LibraryDialog() override;
    QString selectedRoot() const { return root_; }
    bool libraryChanged() const { return changed_; }
    bool originalRootChanged() const { return originalRootChanged_; }
protected:
    void reject() override;
private:
    friend class MainWindowTest;
    void refreshInstalled(std::function<void(const QString &)> finished = {});
    void refreshCatalogView();
    void chooseRoot();
    void noteRootChange(const QString &root);
    void importFile();
    void removeSelected();
    void refreshCatalogs();
    void refreshUpdates(bool force = false);
    void stopCatalogRefresh();
    void fetchNextCatalog();
    void downloadSelected();
    void manageSections();
    bool startDownload(const QString &label);
    void fetchSectionIndex(const LibraryStorage::CatalogItem &item);
    void selectSections(const LibraryStorage::CatalogItem &item, const QByteArray &header);
    void downloadNext(const LibraryStorage::CatalogItem &item, QList<LibraryStorage::SectionPart> parts,
                      qint64 received, qint64 total);
    void downloadFull(const LibraryStorage::CatalogItem &item);
    void fetchFile(const QUrl &url, const QString &name, const LibraryStorage::SectionPart &part,
                   qint64 base, qint64 total, std::function<void(const QString &)> done);
    void addSource();
    void removeSource();
    void startImport(const QString &file, const QByteArray &hash = {}, qint64 bytes = -1,
                     const QString &sourceName = {}, bool packed = false, bool sections = false);
    void finishOperation(const QString &message, bool error = false);
    void setBusy(bool busy, const QString &label = {});
    void runWorker(std::function<void()> task, std::function<void(const QString &)> finished, bool reconcileInstalled = true);
    LibraryStorage::Progress progressCallback();
    QNetworkReply *get(const QUrl &url, const QByteArray &range = {});
    void cancelOperation();
    void saveSources();
    QString root_;
    QString originalRoot_;
    bool originalRootChanged_ = false;
    bool changed_ = false;
    bool busy_ = false;
    bool catalogRefresh_ = false;
    bool nativeValidationFailure_ = false;
    bool closeWhenDone_ = false;
    std::atomic_bool cancelled_ = false;
    QThread *worker_ = nullptr;
    QNetworkAccessManager *network_ = nullptr;
    QPointer<QNetworkReply> reply_, updatesReply_;
    QByteArray updates_;
    std::unique_ptr<QTemporaryDir> download_;
    std::optional<LibraryStorage::Dictionary> editing_;
    LibraryStorage::SectionSelection selection_;
    QList<LibraryStorage::Dictionary> dictionaries_;
    QList<LibraryStorage::CatalogItem> catalog_;
    QStringList pendingSources_;
    QStringList catalogErrors_;
    QLabel *installedSummary_ = nullptr;
    QLabel *availableSummary_ = nullptr;
    QLabel *status_ = nullptr;
    QTreeWidget *installed_ = nullptr;
    QTreeView *available_ = nullptr;
    QLineEdit *filter_ = nullptr;
    QStringList sources_;
    QProgressBar *progress_ = nullptr;
    QAction *chooseButton_ = nullptr;
    QAction *importButton_ = nullptr;
    QPushButton *sectionsButton_ = nullptr;
    QPushButton *removeButton_ = nullptr;
    QPushButton *downloadButton_ = nullptr;
    QPushButton *refreshButton_ = nullptr;
    QAction *addSourceButton_ = nullptr;
    QAction *removeSourceButton_ = nullptr;
    QPushButton *cancelButton_ = nullptr;
};
