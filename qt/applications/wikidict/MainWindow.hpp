#pragma once
#include "DictApi.hpp"
#include "LearningStore.hpp"
#include <QMainWindow>
#include <QImage>
#include <QPointer>
#include <QJsonObject>
#include <memory>

namespace smallthingz { class DesktopUi; class Pane; }
class QLineEdit;
class QListWidget;
class QTextBrowser;
class QSplitter;
class QNetworkAccessManager;
class QNetworkReply;
class QLabel;

class MainWindow final : public QMainWindow {
public:
    MainWindow(smallthingz::DesktopUi &, QString root, QString word);
    ~MainWindow() override;
    bool isLoading() const { return loading_; }
private:
    void applyTheme();
    void chooseRoot();
    void load(QString root, QString language, QString word = {});
    void search(bool more = false);
    void open(QString title = {}, bool visit = true, QString language = {});
    void render();
    void showLearningDialog(int);
    void openSavedWord(SavedWord);
    void resetFolding();
    void loadImage();
    void requestImage(const QUrl &url, bool thumbnail);
    void stopImage();
    void updateActions();
    QVector<SavedWord> learningPool() const { return learning_.pool(sampleWords_); }
    smallthingz::DesktopUi &desktop_;
    LearningStore learning_;
    QVector<SavedWord> sampleWords_;
    std::shared_ptr<DictApi> api_;
    QString root_;
    QJsonObject currentEntry_;
    SavedWord current_;
    QVector<QPair<QString, QString>> visits_;
    int visit_ = -1;
    QSet<QString> toggled_;
    QNetworkAccessManager *network_ = nullptr;
    QPointer<QNetworkReply> imageRequest_;
    QImage thumbnail_;
    bool loading_ = false;
    QSplitter *split_;
    QLineEdit *search_;
    QListWidget *results_;
    QTextBrowser *reader_;
    smallthingz::Pane *page_;
    bool more_ = false;
    QLabel *count_;
    QAction *library_, *back_, *forward_, *random_, *bookmark_;
};
