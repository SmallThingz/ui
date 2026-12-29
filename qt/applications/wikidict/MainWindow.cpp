#include "MainWindow.hpp"
#include "LibraryDialog.hpp"
#include <smallthingz/desktop_ui.hpp>
#include <smallthingz/pane.hpp>
#include <QtWidgets>
#include <QtConcurrent/QtConcurrentRun>
#include <QTextBoundaryFinder>
#include <QNetworkAccessManager>
#include <QNetworkReply>
#include <QUrlQuery>

using namespace smallthingz;

class WordDelegate final : public QStyledItemDelegate {
public:
    using QStyledItemDelegate::QStyledItemDelegate;
    void paint(QPainter *p, const QStyleOptionViewItem &option, const QModelIndex &index) const override {
        QStyleOptionViewItem opt(option);
        initStyleOption(&opt, index);
        const auto language = index.data(Qt::UserRole + 1).toString();
        const auto &fm = opt.fontMetrics;
        const int gap = fm.horizontalAdvance("  ");
        auto bounds = opt.rect.adjusted(gap / 2, 0, -gap / 2, 0);
        const int width = qMin(bounds.width() * 2 / 5, fm.horizontalAdvance(language));
        opt.text = fm.elidedText(opt.text, Qt::ElideRight, qMax(0, bounds.width() - width - gap));
        opt.direction = Qt::LeftToRight;
        const auto *style = opt.widget ? opt.widget->style() : QApplication::style();
        style->drawControl(QStyle::CE_ItemViewItem, &opt, p, opt.widget);
        p->save();
        const bool selected = opt.state & QStyle::State_Selected;
        p->setPen(opt.palette.color(selected ? QPalette::HighlightedText : QPalette::Text));
        if (!selected) p->setOpacity(0.72);
        p->setFont(opt.font);
        p->drawText(bounds, Qt::AlignAbsolute | Qt::AlignRight | Qt::AlignVCenter,
                    fm.elidedText(language, Qt::ElideRight, width));
        p->restore();
    }
};

static QJsonObject json(const QByteArray &data) { return QJsonDocument::fromJson(data).object(); }
static QJsonObject entry(const QByteArray &data) { return json(data)["entries"].toArray().at(0).toObject(); }
static QString textOf(const QJsonObject &block) {
    QString result;
    for (const QJsonValue span : block["spans"].toArray()) result += span["text"].toString();
    return result;
}

static QString markup(const QJsonObject &block) {
    QString result;
    for (const QJsonValue span : block["spans"].toArray()) {
        const auto text = span["text"].toString().toHtmlEscaped().replace("\n", "<br>");
        auto target = span["target"].toString();
        if (target.isEmpty()) result += text;
        else result += "<a href='word:" + QString::fromLatin1(QUrl::toPercentEncoding(target)) + "'>" + text + "</a>";
    }
    return result;
}

static QJsonObject preferredEntry(const QJsonArray &entries, const QString &language) {
    for (const QJsonValue item : entries)
        if (item["language"].toString() == language) return item.toObject();
    return entries.isEmpty() ? QJsonObject{} : entries.first().toObject();
}

static QString clueFor(const QJsonObject &entry) {
    for (const QJsonValue section : entry["sections"].toArray())
        for (const QJsonValue block : section["blocks"].toArray())
            if (block["kind"] == "definition") return textOf(block.toObject());
    return {};
}

static SavedWord savedWordForOrigin(const QJsonObject &entry, const QString &root, const QString &edition) {
    SavedWord word;
    word.title = entry.value(QStringLiteral("title")).toString();
    word.language = entry.value(QStringLiteral("language")).toString();
    word.kind = entry.value(QStringLiteral("kind")).toString();
    word.clue = clueFor(entry);
    word.originRoot = root;
    word.originEdition = edition;
    word.key = learningKey(word.title, word.language);
    word.lastViewed = QDateTime::currentMSecsSinceEpoch();
    word.views = 1;
    return word;
}

MainWindow::MainWindow(DesktopUi &desktop, QString root, QString word) : desktop_(desktop) {
    applyTheme();
    setWindowTitle(tr("WikiDict"));
    resize(1080, 720);
    auto *bar = addToolBar(tr("Dictionary"));
    bar->setMovable(false);
    bar->setIconSize(QSize(18,18));
    bar->setToolButtonStyle(Qt::ToolButtonIconOnly);
    auto command = [&](QString label, QString icon, QStyle::StandardPixmap fallback, QKeySequence key, auto fn) {
        auto *action = bar->addAction(systemIcon(*this, icon, fallback), label, this, fn);
        action->setShortcut(key);
        return action;
    };
    library_ = command(tr("Library"), "folder", QStyle::SP_DirOpenIcon, QKeySequence::Open, [this]{ chooseRoot(); });
    bar->addSeparator();
    back_ = command(tr("Back"), "go-previous", QStyle::SP_ArrowBack, QKeySequence::Back, [this]{ auto item = visits_.at(--visit_); open(item.first, false, item.second); });
    forward_ = command(tr("Forward"), "go-next", QStyle::SP_ArrowForward, QKeySequence::Forward, [this]{ auto item = visits_.at(++visit_); open(item.first, false, item.second); });
    random_ = command(tr("Random word"), "view-refresh", QStyle::SP_BrowserReload, QKeySequence("Ctrl+R"), [this]{
        if (learning_.settings().randomPool == "all") return open();
        auto words = learningPool();
        if (words.isEmpty()) statusBar()->showMessage(tr("No words in the selected collection"), 3500);
        else openSavedWord(words.at(QRandomGenerator::global()->bounded(words.size())));
    });
    search_ = new QLineEdit;
    search_->setInputMethodHints(Qt::ImhNoPredictiveText);
    search_->setPlaceholderText(tr("Search words"));
    search_->setClearButtonEnabled(true);
    search_->addAction(systemIcon(*this, "edit-find", QStyle::SP_FileDialogContentsView), QLineEdit::LeadingPosition);
    bar->addWidget(search_);
    actionsFor(*this)(nullptr, tr("Search"), QKeySequence::Find, [this]{ search_->setFocus(); search_->selectAll(); });
    bar->addSeparator();
    command(tr("History"), "clock", QStyle::SP_FileDialogDetailedView, QKeySequence("Ctrl+H"), [this]{ showLearningDialog(0); });
    command(tr("Bookmarks"), "bookmarks", QStyle::SP_DirLinkIcon, QKeySequence("Ctrl+B"), [this]{ showLearningDialog(1); });
    command(tr("Learn"), "view-grid", QStyle::SP_FileDialogListView, QKeySequence("Ctrl+L"), [this]{ showLearningDialog(2); });
    command(tr("Settings"), "preferences-system", QStyle::SP_FileDialogInfoView, QKeySequence("Ctrl+,"), [this]{ showLearningDialog(3); });

    split_ = new QSplitter;
    split_->setChildrenCollapsible(false);
    setCentralWidget(split_);
    results_ = new QListWidget;
    results_->setItemDelegate(new WordDelegate(results_));
    results_->setUniformItemSizes(true);
    results_->setSpacing(spacing(*this) / 2);
    results_->setMinimumWidth(fontMetrics().horizontalAdvance("Dictionary language"));
    results_->setFrameShape(QFrame::NoFrame);
    results_->viewport()->setAutoFillBackground(false);
    auto *side = new Pane(tr("Words"), results_, split_);
    count_ = new QLabel;
    side->box()->addWidget(count_);
    reader_ = new QTextBrowser;
    reader_->setOpenLinks(false);
    reader_->setFrameShape(QFrame::NoFrame);
    reader_->viewport()->setAutoFillBackground(false);
    page_ = new Pane(tr("WikiDict"), reader_, split_, Surface::Content);
    for (const QString program : {QStringLiteral("spd-say"), QStringLiteral("espeak-ng"), QStringLiteral("espeak")}) {
        const auto executable = QStandardPaths::findExecutable(program);
        if (executable.isEmpty()) continue;
        auto *speak = new IconButton(tr("Pronounce"), "audio-volume-high", QStyle::SP_MediaVolume);
        speak->setIconSize(bar->iconSize());
        page_->header()->addWidget(speak);
        auto *voice = new QProcess(speak);
        auto *busy = new QTimer(speak);
        connect(busy, &QTimer::timeout, speak, [speak, angle = 0]() mutable {
            QPixmap frame(speak->iconSize());
            frame.fill(Qt::transparent);
            QPainter paint(&frame);
            paint.setRenderHint(QPainter::Antialiasing);
            paint.setPen(QPen(speak->palette().color(QPalette::ButtonText), 2));
            paint.drawArc(frame.rect().adjusted(2, 2, -2, -2), angle, 250 * 16);
            angle -= 24 * 16;
            paint.end();
            speak->setIcon(QIcon(frame));
        });
        connect(voice, &QProcess::stateChanged, speak, [busy, speak, icon = speak->icon()](QProcess::ProcessState state) {
            if (state == QProcess::Starting) busy->start(45);
            if (state == QProcess::NotRunning) { busy->stop(); speak->setIcon(icon); }
        });
        connect(voice, &QProcess::errorOccurred, this, [this] { statusBar()->showMessage(tr("Voice unavailable"), 3000); });
        connect(speak, &QToolButton::clicked, this, [this, executable, program, voice] {
            if (voice->state() != QProcess::NotRunning) return;
            if (current_.title.isEmpty()) return;
            const auto code = currentEntry_["language_code"].toString();
            QStringList args;
            if (!code.isEmpty() && code != "und") args << (program == "spd-say" ? "-l" : "-v") << code;
            args << "--" << current_.title;
            if (program == "spd-say") args.prepend("-w");
            voice->start(executable, args);
        });
        break;
    }
    auto *save = new QToolButton;
    bookmark_ = actionsFor(*this)(nullptr, tr("Save word"), QKeySequence("Ctrl+D"), [this]{
        learning_.toggleBookmark(current_);
        updateActions();
    });
    save->setAutoRaise(true);
    save->setIconSize(bar->iconSize());
    bookmark_->setIcon(systemIcon(*this, "bookmarks", QStyle::SP_DialogSaveButton));
    bookmark_->setCheckable(true);
    save->setDefaultAction(bookmark_);
    page_->header()->addWidget(save);
    for (int step : {-1, 1}) {
        auto *zoom = new IconButton(step > 0 ? tr("Larger text") : tr("Smaller text"),
            step > 0 ? "list-add" : "list-remove", step > 0 ? QStyle::SP_ArrowUp : QStyle::SP_ArrowDown);
        zoom->setIconSize(bar->iconSize());
        zoom->setShortcut(step > 0 ? QKeySequence::ZoomIn : QKeySequence::ZoomOut);
        connect(zoom, &QToolButton::clicked, this, [this, step]{
            if (reader_->font().pointSize() + step >= 8 && reader_->font().pointSize() + step <= 32) reader_->zoomIn(step);
        });
        page_->header()->addWidget(zoom);
    }
    split_->setSizes({width() / 4, width() * 3 / 4});
    split_->setStretchFactor(1,1);
    auto *timer = new QTimer(this);
    timer->setSingleShot(true);
    connect(search_, &QLineEdit::textChanged, timer, [timer]{ timer->start(0); });
    connect(timer, &QTimer::timeout, this, [this]{ search(); });
    connect(search_, &QLineEdit::returnPressed, this, [this,timer]{
        timer->stop(); search();
        if (results_->count()) results_->setCurrentRow(0);
    });
    connect(results_, &QListWidget::currentItemChanged, this, [this](QListWidgetItem *item){
        if (item) open(item->data(Qt::UserRole).toString(), true, item->data(Qt::UserRole+1).toString());
    });
    auto *scroll = results_->verticalScrollBar();
    connect(scroll, &QScrollBar::valueChanged, this, [this, scroll](int value) {
        if (more_ && value > 0 && value + scroll->pageStep() >= scroll->maximum()) search(true);
    });
    connect(reader_, &QTextBrowser::anchorClicked, this, [this](const QUrl &url) {
        if (url.scheme() == "library") return chooseRoot();
        if (url.scheme() == "word") return open(url.path(QUrl::FullyDecoded), true, current_.language);
        if (url.scheme() != "section") return;
        const auto id = url.path();
        if (!toggled_.remove(id)) toggled_.insert(id);
        render();
    });
    auto *preview = new QTimer(reader_);
    preview->setSingleShot(true);
    connect(reader_, &QTextBrowser::highlighted, this, [preview](const QUrl &url) {
        preview->stop();
        QToolTip::hideText();
        if (url.scheme() == "word") preview->start(180);
    });
    connect(preview, &QTimer::timeout, this, [this] {
        auto *view = reader_->viewport();
        const auto url = QUrl(reader_->anchorAt(view->mapFromGlobal(QCursor::pos())));
        if (!api_ || url.scheme() != "word") return;
        const auto title = url.path(QUrl::FullyDecoded);
        try {
            auto next = preferredEntry(json(api_->lookup(title))["entries"].toArray(), current_.language);
            const auto clue = clueFor(next);
            const auto tip = clue.isEmpty() ? tr("No installed definition") : clue;
            QToolTip::showText(QCursor::pos(), "<b>" + title.toHtmlEscaped() + "</b><br>" + tip.toHtmlEscaped(), view);
        } catch (const DictApiError &e) { statusBar()->showMessage(QString::fromUtf8(e.what()), 3000); }
    });
    QSettings prefs;
    restoreGeometry(prefs.value("reader/geometry").toByteArray());
    split_->restoreState(prefs.value("reader/splitter").toByteArray());
    if (root.isEmpty()) {
        root = prefs.value("reader/root", QStandardPaths::writableLocation(QStandardPaths::AppDataLocation) + "/dictionaries").toString();
        if (word.isEmpty()) word = prefs.value("reader/word").toString();
    }
    connect(&learning_, &LearningStore::synced, this, [this](bool images, bool folding) {
        applyTheme();
        updateActions();
        if (images) { loadImage(); render(); }
        if (folding) resetFolding();
    });
    load(root, prefs.value("reader/language").toString(), word);
}

MainWindow::~MainWindow() {
    QSettings prefs;
    prefs.setValue("reader/geometry", saveGeometry());
    prefs.setValue("reader/splitter", split_->saveState());
}

void MainWindow::applyTheme() {
    const auto theme = learning_.settings().theme;
    desktop_.setThemeMode(theme == "dark" ? ThemeMode::Dark : theme == "light" ? ThemeMode::Light : ThemeMode::System);
}

void MainWindow::chooseRoot() {
    if (loading_) return;
    LibraryDialog dialog(this, root_);
    dialog.exec();
    if (dialog.libraryChanged() || dialog.originalRootChanged()) load(dialog.selectedRoot(), {});
}

void MainWindow::updateActions() {
    library_->setEnabled(!loading_);
    search_->setEnabled(bool(api_));
    random_->setEnabled(bool(api_));
    back_->setEnabled(visit_ > 0);
    forward_->setEnabled(visit_ + 1 < visits_.size());
    bookmark_->setEnabled(!currentEntry_.isEmpty());
    bookmark_->setChecked(learning_.isBookmarked(current_.key));
    bookmark_->setText(bookmark_->isChecked() ? tr("Remove bookmark") : tr("Save word"));
}

void MainWindow::load(QString root, QString language, QString word) {
    if (loading_) return;
    root_ = QDir(root).absolutePath();
    loading_ = true;
    visits_.clear();
    visit_ = -1;
    api_.reset();
    sampleWords_.clear();
    currentEntry_ = {};
    current_ = {};
    search_->clear();
    results_->clear();
    more_ = false;
    stopImage();
    count_->clear();
    page_->setTitle(tr("WikiDict"));
    reader_->setPlainText(tr("Opening dictionaries…"));
    updateActions();

    struct Dataset {
        std::shared_ptr<DictApi> api;
        QString error;
        QVector<SavedWord> sample;
    };
    auto *watch = new QFutureWatcher<Dataset>(this);
    connect(watch, &QFutureWatcherBase::finished, this, [this,watch,word,language]{
        watch->deleteLater();
        auto data = watch->result();
        loading_ = false;
        api_ = data.api;
        sampleWords_ = std::move(data.sample);
        updateActions();
        if (!api_) {
            reader_->setHtml(tr("<a href='library:open'>Open library</a>"));
            if (!data.error.isEmpty()) statusBar()->showMessage(data.error, 5000);
            else if (!QCoreApplication::arguments().contains("--smoke"))
                QTimer::singleShot(0, this, &MainWindow::chooseRoot);
            return;
        }
        QSettings prefs;
        prefs.setValue("reader/root", root_);
        prefs.remove("reader/word");
        search();
        search_->setFocus();
        reader_->setPlainText(tr("Search words"));
        if (!word.isEmpty()) open(word, true, language);
        else if (results_->count()) results_->setCurrentRow(0);
    });
    watch->setFuture(QtConcurrent::run([root = root_]{
        Dataset data;
        try {
            LibraryStorage::recoverPendingMutation(root);
            if (!QDir(root + "/languages").exists()) return data;
            auto api = std::make_shared<DictApi>(root);
            if (json(api->languages())["languages"].toArray().isEmpty()) return data;
            api->select({}, "library");
            data.api = api;
            const auto edition = LibraryStorage::editionIdentity(root);
            QSet<QString> seen;
            for (int i=0; i<32; ++i) {
                auto item = savedWordForOrigin(entry(api->random()), root, edition);
                if (!item.clue.isEmpty() && !seen.contains(item.key)) data.sample.append(item);
                seen.insert(item.key);
            }
        } catch (const std::exception &error) { data.error = QString::fromUtf8(error.what()); }
        return data;
    }));
}

void MainWindow::search(bool more) {
    if (!api_) return;
    try {
        const QSignalBlocker block(results_);
        more_ = false;
        if (!more) results_->clear();
        auto response = json(api_->search(search_->text().trimmed(), 100, results_->count()));
        for (const QJsonValue match : response["matches"].toArray()) {
            const auto title = match["title"].toString();
            const auto language = match["language"].toString();
            auto *item = new QListWidgetItem(title, results_);
            item->setData(Qt::UserRole, title);
            item->setData(Qt::UserRole+1, language);
            item->setData(Qt::AccessibleTextRole, title + ", " + language);
        }
        more_ = response["has_more"].toBool();
        auto total = response["total_matches"].toInteger();
        count_->setText(total == 1 ? tr("1 match") : total ? tr("%L1 matches").arg(total) : tr("No matches"));
    } catch (const std::exception &e) { count_->setText(QString::fromUtf8(e.what())); }
}

void MainWindow::openSavedWord(SavedWord word) {
    if (loading_) return;
    if (!word.originRoot.isEmpty() && (!api_ || root_ != word.originRoot))
        load(word.originRoot, word.language, word.title);
    else open(word.title, true, word.language);
}

void MainWindow::open(QString title, bool visit, QString language) {
    if (!api_) return;
    try {
        const auto entries = json(title.isEmpty() ? api_->random() : api_->lookup(title))["entries"].toArray();
        auto next = preferredEntry(entries, language);
        if (next.isEmpty()) {
            statusBar()->showMessage(tr("Word not found"), 3000);
            return;
        }
        currentEntry_ = next;
        current_ = savedWordForOrigin(next, root_, LibraryStorage::editionIdentity(root_));
        const auto location = qMakePair(current_.title, current_.language);
        if (visit && visits_.value(visit_) != location) {
            visits_.resize(++visit_);
            visits_.append(location);
        }
        QSettings().setValue("reader/word", current_.title);
        QSettings().setValue("reader/language", current_.language);
        learning_.record(current_);
        updateActions();
        const QSignalBlocker block(results_);
        auto matches = results_->findItems(current_.title, Qt::MatchExactly | Qt::MatchCaseSensitive);
        QListWidgetItem *selected = nullptr;
        for (auto *item : matches)
            if (item->data(Qt::UserRole + 1).toString() == current_.language) { selected = item; break; }
        results_->setCurrentItem(selected);
        page_->setTitle(current_.language);
        loadImage();
        resetFolding();
        reader_->verticalScrollBar()->setValue(0);
    } catch (const std::exception &e) { statusBar()->showMessage(QString::fromUtf8(e.what()), 5000); }
}

void MainWindow::stopImage() {
    if (imageRequest_) {
        auto *reply = imageRequest_.data();
        imageRequest_.clear();
        reply->abort();
    }
    thumbnail_ = {};
}

void MainWindow::loadImage() {
    stopImage();
    if (!learning_.settings().onlineImages || current_.title.isEmpty()) return;
    auto edition = currentEntry_["edition"].toString().section("wiktionary", 0, 0);
    static const QRegularExpression code("^[a-z][a-z0-9-]{0,32}$");
    if (!code.match(edition).hasMatch()) edition = "en";
    QUrl url("https://" + edition + ".wiktionary.org/w/api.php");
    QUrlQuery query("action=query&format=json&formatversion=2&prop=pageimages&piprop=thumbnail&pithumbsize=320");
    query.addQueryItem("titles", QString::fromLatin1(QUrl::toPercentEncoding(current_.title)));
    url.setQuery(query);
    requestImage(url, false);
}

void MainWindow::requestImage(const QUrl &url, bool thumbnail) {
    if (thumbnail && (url.scheme() != "https" || url.host() != "upload.wikimedia.org" ||
                      url.port(443) != 443 || !url.userInfo().isEmpty())) return;
    if (!network_) network_ = new QNetworkAccessManager(this);
    QNetworkRequest request(url);
    request.setTransferTimeout(8000);
    request.setRawHeader("User-Agent", "WikiDict/0.1.0 (https://github.com/SmallThingz/wikidict)");
    request.setAttribute(QNetworkRequest::RedirectPolicyAttribute, QNetworkRequest::ManualRedirectPolicy);
    auto *reply = network_->get(request);
    imageRequest_ = reply;
    constexpr qint64 maxBytes = 2 * 1024 * 1024;
    reply->setReadBufferSize(maxBytes + 1);
    connect(reply, &QNetworkReply::readyRead, reply, [reply] {
        if (reply->bytesAvailable() > maxBytes) reply->abort();
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, thumbnail] {
        reply->deleteLater();
        if (imageRequest_ != reply || reply->error() != QNetworkReply::NoError ||
            reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt() != 200) return;
        if (!thumbnail) {
            const auto pages = json(reply->readAll())["query"].toObject()["pages"].toArray();
            if (!pages.isEmpty()) {
                const QUrl source(pages.first()["thumbnail"].toObject()["source"].toString());
                if (!source.isEmpty()) requestImage(source, true);
            }
            return;
        }
        QBuffer bytes;
        bytes.setData(reply->readAll());
        bytes.open(QIODevice::ReadOnly);
        QImageReader image(&bytes);
        const auto format = image.format();
        if (format != "jpeg" && format != "png" && format != "webp") return;
        const auto size = image.size();
        if (size.isEmpty() || size.width() > 2048 || size.height() > 2048) return;
        thumbnail_ = image.read();
        if (!thumbnail_.isNull()) render();
    });
}

void MainWindow::resetFolding() {
    toggled_.clear();
    render();
}

void MainWindow::render() {
    if (currentEntry_.isEmpty()) return;
    const auto y = reader_->verticalScrollBar()->value();
    QString html = "<style>p {margin:3px 0} h1,h3,h4 {margin:6px 0 2px}</style>";
    if (!thumbnail_.isNull()) {
        const auto width = std::min(180, reader_->viewport()->width() / 3);
        auto size = thumbnail_.size().scaled(width, 160, Qt::KeepAspectRatio);
        html += QString("<img src='wiki:thumbnail' align='right' width='%1' height='%2'>")
                    .arg(size.width()).arg(size.height());
    }
    html += "<h1>" + current_.title.toHtmlEscaped() + "</h1>";
    const auto &expanded = learning_.settings().expandedTags;
    auto toggle = [&](const QString &id, const QString &name, bool initial, const QString &element) {
        const bool visible = initial != toggled_.contains(id);
        html += "<" + element + "><a href='section:" + id + "'>" +
                (visible ? "<img src='wiki:expanded'> " : "<img src='wiki:collapsed'> ") +
                name.toHtmlEscaped() + "</a></" + element + ">";
        return visible;
    };
    int index = 0;
    for (const QJsonValue section : currentEntry_["sections"].toArray()) {
        const auto id = QString::number(index++);
        const bool child = section["level"].toInt() == 4;

        const auto blocks = section["blocks"].toArray();
        const int tag = blocks.isEmpty() ? 0 : blocks.first()["tag"].toInt();
        const bool examples = !child && std::any_of(blocks.begin(), blocks.end(), [](const QJsonValue &block) {
            return block["kind"] == "example";
        });
        const auto title = section["title"].toString();
        if (child && !toggle(id, title, expanded.contains(tag), "h4")) continue;
        if (!child && !examples) html += "<h3>" + title.toHtmlEscaped() + "</h3>";
        const bool showExamples = examples && toggle(id, title, expanded.contains(3), "h3");
        int number = 0;
        for (qsizetype i = 0; i < blocks.size(); ++i) {
            const auto block = blocks[i].toObject();
            const auto kind = block["kind"].toString();
            if (kind == "example") {
                if (showExamples) html += "<p style='margin-left:16px'><i>" + markup(block) + "</i></p>";
            } else if (kind == "definition") {
                const auto n = block["number"].toString();
                ++number;
                html += "<p><b>" + (n.isEmpty() ? QString::number(number) : n.toHtmlEscaped())
                      + ".</b> " + markup(block) + "</p>";
            } else {
                html += "<p>" + markup(block) + "</p>";
            }
        }
    }
    reader_->setHtml(html);
    const int arrowSize = reader_->fontMetrics().height() * 2 / 3;
    auto arrow = [&](const char *url, QStyle::StandardPixmap icon) {
        auto pixmap = reader_->style()->standardIcon(icon).pixmap(arrowSize, arrowSize);
        {
            QPainter tint(&pixmap);
            tint.setCompositionMode(QPainter::CompositionMode_SourceIn);
            tint.fillRect(QRectF(QPointF(), pixmap.deviceIndependentSize()), reader_->palette().color(QPalette::Link));
        }
        reader_->document()->addResource(QTextDocument::ImageResource, QUrl(url), pixmap);
    };
    arrow("wiki:expanded", QStyle::SP_ArrowDown);
    arrow("wiki:collapsed", QStyle::SP_ArrowRight);
    if (!thumbnail_.isNull()) {
        reader_->document()->addResource(QTextDocument::ImageResource, QUrl("wiki:thumbnail"), thumbnail_);
        reader_->viewport()->update();
    }
    reader_->verticalScrollBar()->setValue(y);
}

void MainWindow::showLearningDialog(int tab) {
    QDialog dialog(this);
    dialog.setObjectName(QStringLiteral("learningDialog"));
    dialog.setWindowTitle(QStringLiteral("Saved words & learning"));
    dialog.resize(760, 620);
    auto *layout = new QVBoxLayout(&dialog);
    auto *tabs = new QTabWidget(&dialog);
    tabs->setObjectName(QStringLiteral("learningDialogTabs"));
    layout->addWidget(tabs, 1);
    // Lists already own their scrolling. Keep the larger practice/settings
    // pages contained so a hidden page cannot push Close off a small display.
    const auto addScrollablePage = [tabs](QWidget *page, const QString &label, const QString &name) {
        auto *scroll = new QScrollArea(tabs);
        scroll->setObjectName(name);
        scroll->setFrameShape(QFrame::NoFrame);
        scroll->setFocusPolicy(Qt::NoFocus);
        scroll->setWidgetResizable(true);
        scroll->setWidget(page);
        tabs->addTab(scroll, label);
    };

    auto populateWords = [](QListWidget *list, const QVector<SavedWord> &words) {
        list->clear();
        for (const SavedWord &word : words) {
            const QString origin = word.originEdition.isEmpty() ? QStringLiteral("Unknown edition") : word.originEdition;
            auto *item = new QListWidgetItem(word.title, list);
            item->setData(Qt::UserRole, word.key);
            item->setData(Qt::UserRole + 1, word.language);
            item->setToolTip(origin + "\n" + word.clue + "\n" + (word.originRoot.isEmpty() ? QStringLiteral("Original dictionary unknown") : QDir::toNativeSeparators(word.originRoot)));
        }
    };
    auto makeWordList = [&](const QVector<SavedWord> &words) {
        auto *list = new QListWidget(tabs);
        list->setItemDelegate(new WordDelegate(list));
        list->setUniformItemSizes(true);
        populateWords(list, words);
        return list;
    };
    const auto addWordList = [](QVBoxLayout *layout, QListWidget *list, const QString &emptyText) {
        auto *empty = new QLabel(emptyText);
        empty->setObjectName(QStringLiteral("savedWordsEmpty"));
        empty->setTextFormat(Qt::PlainText);
        empty->setTextInteractionFlags(Qt::NoTextInteraction);
        empty->setFocusPolicy(Qt::NoFocus);
        empty->setAlignment(Qt::AlignLeft | Qt::AlignTop);
        layout->addWidget(list, 1);
        layout->addWidget(empty, 1);
        return empty;
    };

    auto *historyPage = new QWidget(tabs);
    auto *historyLayout = new QVBoxLayout(historyPage);
    auto *historyList = makeWordList(learning_.history());
    auto *clearHistory = new IconButton(tr("Clear history"), "edit-clear-history", QStyle::SP_TrashIcon, historyPage);
    clearHistory->setEnabled(!learning_.history().isEmpty());
    auto *removeHistory = new IconButton(tr("Remove selected word"), "list-remove", QStyle::SP_DialogDiscardButton, historyPage);
    auto *historyEmpty = addWordList(historyLayout, historyList, QStringLiteral("No history yet."));
    auto *historyTools = new QHBoxLayout;
    historyTools->addStretch();
    historyTools->addWidget(removeHistory);
    historyTools->addWidget(clearHistory);
    historyLayout->addLayout(historyTools);
    tabs->addTab(historyPage, QStringLiteral("History"));
    auto *bookmarkPage = new QWidget(tabs);
    auto *bookmarkLayout = new QVBoxLayout(bookmarkPage);
    auto *bookmarkList = makeWordList(learning_.bookmarks());
    auto *removeBookmark = new IconButton(tr("Remove selected bookmark"), "list-remove", QStyle::SP_DialogDiscardButton, bookmarkPage);
    auto *bookmarkEmpty = addWordList(bookmarkLayout, bookmarkList, QStringLiteral("No bookmarks yet."));
    bookmarkLayout->addWidget(removeBookmark, 0, Qt::AlignRight);
    tabs->addTab(bookmarkPage, QStringLiteral("Bookmarks"));

    const auto selectedWordItem = [](QListWidget *list) -> QListWidgetItem * {
        const auto selected = list->selectedItems();
        if (selected.size() != 1) return nullptr;
        auto *item = selected.first();
        return (item->flags() & Qt::ItemIsEnabled) &&
            !item->data(Qt::UserRole).toString().isEmpty() ? item : nullptr;
    };
    const auto updateEmptyWordList = [](QListWidget *list, QLabel *empty) {
        const bool hasWords = list->count() != 0;
        list->setVisible(hasWords);
        empty->setVisible(!hasWords);
    };
    updateEmptyWordList(historyList, historyEmpty);
    updateEmptyWordList(bookmarkList, bookmarkEmpty);
    auto updateWordRemoval = [&] {
        removeHistory->setEnabled(selectedWordItem(historyList) != nullptr);
        removeBookmark->setEnabled(selectedWordItem(bookmarkList) != nullptr);
    };
    connect(historyList, &QListWidget::itemSelectionChanged, &dialog, updateWordRemoval);
    connect(bookmarkList, &QListWidget::itemSelectionChanged, &dialog, updateWordRemoval);
    updateWordRemoval();

    auto openFrom = [&](QListWidgetItem *item, const QVector<SavedWord> &words) {
        if (!item || !(item->flags() & Qt::ItemIsEnabled)) return;
        const QString key = item->data(Qt::UserRole).toString();
        const auto it = std::find_if(words.cbegin(), words.cend(), [&](const SavedWord &word) { return word.key == key; });
        if (it != words.cend()) { dialog.accept(); openSavedWord(*it); }
    };
    connect(historyList, &QListWidget::itemActivated, &dialog, [&](QListWidgetItem *item) { openFrom(item, learning_.history()); });
    connect(bookmarkList, &QListWidget::itemActivated, &dialog, [&](QListWidgetItem *item) { openFrom(item, learning_.bookmarks()); });
    connect(clearHistory, &QToolButton::clicked, &dialog, [&] {
        if (QMessageBox::question(&dialog, QStringLiteral("Clear history?"), QStringLiteral("Remove all viewed words from history? Saved words and learning scores will stay."), QMessageBox::Yes | QMessageBox::No, QMessageBox::No) != QMessageBox::Yes) return;
        learning_.clearHistory(); historyList->clear();
        clearHistory->setEnabled(false);
        updateEmptyWordList(historyList, historyEmpty);
        updateWordRemoval();
    });
    connect(removeHistory, &QToolButton::clicked, &dialog, [&] {
        auto *item = selectedWordItem(historyList);
        if (!item) return;
        learning_.removeHistory(item->data(Qt::UserRole).toString());
        delete item;
        updateEmptyWordList(historyList, historyEmpty);
        updateWordRemoval();
        clearHistory->setEnabled(!learning_.history().isEmpty());
    });
    connect(removeBookmark, &QToolButton::clicked, &dialog, [&] {
        auto *item = selectedWordItem(bookmarkList); if (!item) return;
        learning_.removeBookmark(item->data(Qt::UserRole).toString()); delete item;
        updateEmptyWordList(bookmarkList, bookmarkEmpty);
        updateWordRemoval();
        if (currentEntry_.isEmpty()) return;
        updateActions();
    });
    QVector<SavedWord> pool = learningPool();
    auto shuffled = [](QVector<SavedWord> values) {
        for (qsizetype i = values.size() - 1; i > 0; --i) {
            const qsizetype j = QRandomGenerator::global()->bounded(static_cast<int>(i + 1));
            values.swapItemsAt(i, j);
        }
        return values;
    };

    auto *learnPage = new QWidget(tabs);
    auto *learnLayout = new QVBoxLayout(learnPage);
    auto *gamePicker = new QComboBox(learnPage);
    auto *poolStatus = new QLabel(learnPage);
    poolStatus->setWordWrap(true);
    gamePicker->addItems({QStringLiteral("Definition quiz"), QStringLiteral("Flashcards"), QStringLiteral("Unscramble")});
    auto *games = new QStackedWidget(learnPage);
    learnLayout->addWidget(gamePicker);
    learnLayout->addWidget(poolStatus);
    learnLayout->addWidget(games, 1);
    addScrollablePage(learnPage, QStringLiteral("Learn"), QStringLiteral("learningPracticeScroll"));

    auto *quizPage = new QWidget(games);
    auto *quizLayout = new QVBoxLayout(quizPage);
    auto *quizScore = new QLabel(QStringLiteral("0 / 0"), quizPage);
    auto *quizClue = new QLabel(quizPage);
    quizClue->setTextFormat(Qt::PlainText);
    quizClue->setWordWrap(true);
    quizClue->setTextInteractionFlags(Qt::TextSelectableByMouse);
    quizLayout->addWidget(quizScore);
    quizLayout->addWidget(quizClue, 1);
    QVector<QPushButton *> quizButtons;
    for (int i = 0; i < 4; ++i) { auto *button = new QPushButton(quizPage); quizButtons.push_back(button); quizLayout->addWidget(button); }
    auto *quizNext = new QPushButton(QStringLiteral("Next"), quizPage);
    quizLayout->addWidget(quizNext);
    games->addWidget(quizPage);
    SavedWord quizAnswer;
    int quizRight = 0;
    int quizTotal = 0;
    auto populateQuiz = [&] {
        if (quizTotal >= learning_.settings().quizLength) { quizRight = 0; quizTotal = 0; }
        quizScore->setText(QStringLiteral("%1 / %2 · %3 questions").arg(quizRight).arg(quizTotal).arg(learning_.settings().quizLength));
        QSet<QString> distinctTitles;
        for (const SavedWord &word : pool) distinctTitles.insert(word.title);
        if (distinctTitles.size() < 2) {
            quizAnswer = {};
            quizClue->setText(QStringLiteral("Open or bookmark at least two different words first."));
            for (auto *button : quizButtons) button->hide();
            quizNext->setEnabled(false);
            return;
        }
        quizAnswer = pool.at(QRandomGenerator::global()->bounded(pool.size()));
        quizClue->setText(quizAnswer.clue);
        QVector<SavedWord> candidates;
        candidates.push_back(quizAnswer);
        QSet<QString> candidateTitles{quizAnswer.title};
        for (const SavedWord &word : shuffled(pool)) {
            if (candidateTitles.contains(word.title)) continue;
            candidateTitles.insert(word.title);
            candidates.push_back(word);
            if (candidates.size() == 4) break;
        }
        candidates = shuffled(candidates);
        for (int i = 0; i < quizButtons.size(); ++i) {
            auto *button = quizButtons[i];
            if (i >= candidates.size()) { button->hide(); continue; }
            button->show(); button->setEnabled(true); button->setText(QString(candidates[i].title).replace(QChar('&'), QStringLiteral("&&"))); button->setProperty("wordKey", candidates[i].key);
        }
        quizNext->setEnabled(false);
    };
    for (auto *button : quizButtons) connect(button, &QPushButton::clicked, &dialog, [&, button] {
        if (!button->isEnabled()) return;
        const bool correct = button->property("wordKey").toString() == quizAnswer.key;
        learning_.answer(quizAnswer.key, correct);
        ++quizTotal; if (correct) ++quizRight;
        quizScore->setText(QStringLiteral("%1 / %2 · %3 questions").arg(quizRight).arg(quizTotal).arg(learning_.settings().quizLength));
        for (auto *candidate : quizButtons) {
            candidate->setEnabled(false);
            if (candidate->property("wordKey").toString() == quizAnswer.key) candidate->setText(candidate->text() + QStringLiteral(" ✓"));
        }
        if (!correct) button->setText(button->text() + QStringLiteral(" ✗"));
        quizNext->setText(quizTotal >= learning_.settings().quizLength ? QStringLiteral("New round") : QStringLiteral("Next"));
        quizNext->setEnabled(true);
    });
    connect(quizNext, &QPushButton::clicked, &dialog, populateQuiz);
    populateQuiz();
    auto *cardPage = new QWidget(games);
    auto *cardLayout = new QVBoxLayout(cardPage);
    auto *cardTitle = new QLabel(cardPage);
    cardTitle->setTextFormat(Qt::PlainText);
    cardTitle->setWordWrap(true);
    QFont cardFont = cardTitle->font(); cardFont.setPointSize(26); cardFont.setBold(true); cardTitle->setFont(cardFont);
    auto *cardClue = new QLabel(QStringLiteral("Recall the definition, then reveal it."), cardPage);
    cardClue->setTextFormat(Qt::PlainText);
    cardClue->setWordWrap(true);
    auto *revealCard = new QPushButton(QStringLiteral("Reveal"), cardPage);
    auto *readCard = new QPushButton(QStringLiteral("Read entry"), cardPage);
    auto *cardGrades = new QWidget(cardPage);
    auto *gradeLayout = new QHBoxLayout(cardGrades); gradeLayout->setContentsMargins(0, 0, 0, 0);
    auto *again = new QPushButton(QStringLiteral("Again"), cardGrades);
    auto *gotIt = new QPushButton(QStringLiteral("Got it"), cardGrades);
    gradeLayout->addWidget(again); gradeLayout->addWidget(gotIt);
    cardLayout->addWidget(cardTitle);
    cardLayout->addWidget(cardClue, 1);
    cardLayout->addWidget(revealCard);
    cardLayout->addWidget(cardGrades);
    cardLayout->addWidget(readCard);
    games->addWidget(cardPage);

    SavedWord card;
    auto nextCard = [&] {
        if (pool.isEmpty()) { card = {}; cardTitle->setText(QStringLiteral("No words yet")); cardClue->setText(QStringLiteral("Open or bookmark words first.")); revealCard->setEnabled(false); readCard->setEnabled(false); cardGrades->hide(); return; }
        card = pool.at(QRandomGenerator::global()->bounded(pool.size()));
        cardTitle->setText(card.title);
        cardClue->setText(QStringLiteral("Recall the definition, then reveal it."));
        revealCard->setEnabled(true); revealCard->show(); cardGrades->hide();
        readCard->setEnabled(true);
    };
    connect(revealCard, &QPushButton::clicked, &dialog, [&] {
        const bool transferFocus = revealCard->hasFocus();
        const auto reason = dialog.testAttribute(Qt::WA_KeyboardFocusChange) ? Qt::ShortcutFocusReason : Qt::OtherFocusReason;
        cardClue->setText(card.clue); revealCard->hide(); cardGrades->show();
        if (transferFocus && again->isVisible() && again->isEnabled()) again->setFocus(reason);
    });
    const auto gradeCard = [&](QPushButton *grade, bool correct) {
        const bool transferFocus = grade->hasFocus();
        const auto reason = dialog.testAttribute(Qt::WA_KeyboardFocusChange) ? Qt::ShortcutFocusReason : Qt::OtherFocusReason;
        learning_.answer(card.key, correct);
        nextCard();
        // Only an activated grade returns focus; source refreshes must not steal it.
        if (transferFocus && revealCard->isVisible() && revealCard->isEnabled()) revealCard->setFocus(reason);
    };
    connect(again, &QPushButton::clicked, &dialog, [&] { gradeCard(again, false); });
    connect(gotIt, &QPushButton::clicked, &dialog, [&] { gradeCard(gotIt, true); });
    connect(readCard, &QPushButton::clicked, &dialog, [&] { if (!card.key.isEmpty()) { dialog.accept(); openSavedWord(card); } });
    nextCard();
    auto *scramblePage = new QWidget(games);
    auto *scrambleLayout = new QVBoxLayout(scramblePage);
    auto *scrambled = new QLabel(scramblePage);
    scrambled->setTextFormat(Qt::PlainText);
    scrambled->setWordWrap(true);
    QFont scrambleFont = scrambled->font(); scrambleFont.setPointSize(24); scrambleFont.setBold(true); scrambled->setFont(scrambleFont);
    auto *scrambleClue = new QLabel(scramblePage); scrambleClue->setWordWrap(true);
    scrambleClue->setTextFormat(Qt::PlainText);
    class ScrambleAnswerEdit final : public QLineEdit {
    public:
        using QLineEdit::QLineEdit;
    protected:
        void keyPressEvent(QKeyEvent *event) override {
            QLineEdit::keyPressEvent(event);
            // Return submits this answer. Keep it from activating the dialog's default Close button.
            if (event->key() == Qt::Key_Return || event->key() == Qt::Key_Enter) event->accept();
        }
    };
    auto *scrambleInput = new ScrambleAnswerEdit(scramblePage);
    scrambleInput->setInputMethodHints(Qt::ImhNoPredictiveText);
    scrambleInput->setPlaceholderText(QStringLiteral("Type the word"));
    scrambleInput->setAccessibleName(QStringLiteral("Unscramble answer"));
    auto *scrambleResult = new QLabel(scramblePage);
    scrambleResult->setTextFormat(Qt::PlainText);
    auto *scrambleCheck = new QPushButton(QStringLiteral("Check"), scramblePage);
    auto *scrambleNext = new QPushButton(QStringLiteral("Next"), scramblePage); scrambleNext->hide();
    scrambleLayout->addWidget(scrambled);
    scrambleLayout->addWidget(scrambleClue, 1);
    scrambleLayout->addWidget(scrambleInput);
    scrambleLayout->addWidget(scrambleResult);
    scrambleLayout->addWidget(scrambleCheck);
    scrambleLayout->addWidget(scrambleNext);
    games->addWidget(scramblePage);

    SavedWord scrambleWord;
    bool scrambleAnswered = false;
    const auto graphemes = [](const QString &text) {
        QStringList characters;
        QTextBoundaryFinder boundaries(QTextBoundaryFinder::Grapheme, text);
        int start = 0;
        for (int end = boundaries.toNextBoundary(); end >= 0; end = boundaries.toNextBoundary()) {
            characters.append(text.mid(start, end - start));
            start = end;
        }
        return characters;
    };
    auto nextScramble = [&] {
        QVector<SavedWord> words;
        for (const SavedWord &word : pool) if (graphemes(word.title).size() > 2) words.push_back(word);
        if (words.isEmpty()) {
            scrambleWord = {};
            scrambleAnswered = false;
            scrambled->setText(QStringLiteral("No longer words yet"));
            scrambleClue->setText(QStringLiteral("Save a longer word."));
            scrambleInput->clear();
            scrambleInput->setEnabled(false);
            scrambleResult->clear();
            scrambleCheck->setEnabled(false);
            scrambleCheck->show();
            scrambleNext->hide();
            return;
        }
        scrambleWord = words.at(QRandomGenerator::global()->bounded(words.size()));
        QStringList characters = graphemes(scrambleWord.title);
        for (qsizetype i = characters.size() - 1; i > 0; --i) characters.swapItemsAt(i, QRandomGenerator::global()->bounded(static_cast<int>(i + 1)));
        QString letters = characters.join(QString());
        if (letters == scrambleWord.title && characters.size() > 1) {
            std::rotate(characters.begin(), characters.begin() + 1, characters.end());
            letters = characters.join(QString());
        }
        scrambleAnswered = false;
        scrambleInput->setEnabled(true);
        scrambled->setText(letters); scrambleClue->setText(scrambleWord.clue); scrambleInput->clear(); scrambleResult->clear();
        scrambleCheck->show(); scrambleCheck->setEnabled(true); scrambleNext->hide();
    };
    auto checkScramble = [&] {
        if (scrambleWord.key.isEmpty() || scrambleAnswered) return;
        scrambleAnswered = true;
        const bool correct = scrambleInput->text().trimmed().normalized(QString::NormalizationForm_C)
            .compare(scrambleWord.title.normalized(QString::NormalizationForm_C), Qt::CaseInsensitive) == 0;
        learning_.answer(scrambleWord.key, correct);
        scrambleResult->setText(correct ? QStringLiteral("Correct.") : QStringLiteral("Answer: %1").arg(scrambleWord.title));
        scrambleCheck->hide(); scrambleNext->show();
    };
    connect(scrambleCheck, &QPushButton::clicked, &dialog, checkScramble);
    connect(scrambleInput, &QLineEdit::returnPressed, &dialog, checkScramble);
    connect(scrambleNext, &QPushButton::clicked, &dialog, nextScramble);
    nextScramble();

    connect(gamePicker, &QComboBox::currentIndexChanged, games, &QStackedWidget::setCurrentIndex);

    auto *settingsPage = new QWidget(tabs);
    auto *form = new QFormLayout(settingsPage);
    form->setRowWrapPolicy(QFormLayout::WrapLongRows);
    form->setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
    auto *rememberHistory = new QCheckBox(settingsPage); rememberHistory->setChecked(learning_.settings().historyEnabled);
    static constexpr int limits[] = {100,1000,2000,3000,4000,5000,6000,10000,20000,30000,40000,50000,60000,100000};
    auto *historyLimit = new QSlider(Qt::Horizontal, settingsPage);
    historyLimit->setRange(0, std::size(limits)-1);
    historyLimit->setTickPosition(QSlider::TicksBelow);
    historyLimit->setTickInterval(1);
    historyLimit->setValue(std::lower_bound(std::begin(limits), std::end(limits), learning_.settings().historyLimit)-std::begin(limits));
    auto *historyValue = new QLabel(QLocale().toString(limits[historyLimit->value()]), settingsPage);
    auto *limitRow = new QHBoxLayout;
    limitRow->addWidget(historyLimit);
    limitRow->addWidget(historyValue);
    historyLimit->setObjectName(QStringLiteral("learningHistoryLimit"));
    auto *quizLength = new QSpinBox(learnPage); quizLength->setRange(3, 50); quizLength->setValue(learning_.settings().quizLength);
    auto *randomPool = new QComboBox(learnPage);
    randomPool->addItem(QStringLiteral("All dictionary words"), QStringLiteral("all"));
    randomPool->addItem(QStringLiteral("History"), QStringLiteral("history"));
    randomPool->addItem(QStringLiteral("Bookmarks"), QStringLiteral("bookmarks"));
    randomPool->setCurrentIndex(std::max(0, randomPool->findData(learning_.settings().randomPool)));
    auto *theme = new QComboBox(settingsPage);
    theme->addItem(QStringLiteral("System"), QStringLiteral("system")); theme->addItem(QStringLiteral("Light"), QStringLiteral("light")); theme->addItem(QStringLiteral("Dark"), QStringLiteral("dark"));
    theme->setCurrentIndex(std::max(0, theme->findData(learning_.settings().theme)));
    auto *resetStudy = new IconButton(tr("Reset scores"), "edit-undo", QStyle::SP_BrowserReload, learnPage);
    form->addRow(QStringLiteral("Remember viewed words"), rememberHistory);
    form->addRow(tr("History limit"), limitRow);
    auto *practiceOptions = new QFormLayout;
    practiceOptions->addRow(tr("Questions"), quizLength);
    practiceOptions->addRow(tr("Practice words"), randomPool);
    learnLayout->insertLayout(1, practiceOptions);
    form->addRow(QStringLiteral("Theme"), theme);
    auto *images = new QCheckBox(settingsPage);
    images->setChecked(learning_.settings().onlineImages);
    images->setToolTip(tr("Look up the open word on Wiktionary for a thumbnail"));
    form->addRow(tr("Online images"), images);
    connect(images, &QCheckBox::toggled, &dialog, [this](bool value) {
        learning_.setOnlineImages(value);
        loadImage();
        render();
    });
    auto *sync = new QLabel(learning_.syncStatus(), settingsPage);
    auto *syncNow = new IconButton(tr("Sync now"), "view-refresh", QStyle::SP_BrowserReload, settingsPage);
    auto *syncRow = new QHBoxLayout;
    syncRow->addWidget(sync, 1);
    syncRow->addWidget(syncNow);
    form->addRow(tr("Sync"), syncRow);
    connect(syncNow, &QToolButton::clicked, &learning_, &LearningStore::syncNow);
    connect(&learning_, &LearningStore::syncStatusChanged, sync, &QLabel::setText);
    form->addRow(new QLabel(tr("Collapse Sections")));
    const QStringList details = { tr("Examples"), tr("Etymology"), tr("Pronunciation"), tr("Headword forms"),
        tr("Synonyms"), tr("Antonyms"), tr("Usage notes"), tr("Related terms"), tr("Derived terms"),
        tr("Translations"), tr("Forms"), tr("References") };
    for (int tag = 3; tag < 3 + details.size(); ++tag) {
        auto *fold = new QCheckBox(settingsPage);
        fold->setChecked(!learning_.settings().expandedTags.contains(tag));
        form->addRow(details.at(tag - 3), fold);
        connect(&learning_, &LearningStore::synced, fold, [this, tag, fold] {
            const QSignalBlocker block(fold);
            fold->setChecked(!learning_.settings().expandedTags.contains(tag));
        });
        connect(fold, &QCheckBox::toggled, &dialog, [this, tag](bool checked) {
            learning_.setExpanded(tag, !checked);
            resetFolding();
        });
    }
    learnLayout->addWidget(resetStudy, 0, Qt::AlignRight);
    addScrollablePage(settingsPage, QStringLiteral("Settings"), QStringLiteral("learningSettingsScroll"));

    connect(rememberHistory, &QCheckBox::toggled, &dialog, [this](bool value) { learning_.setHistoryEnabled(value); });
    auto saveLimit = [this,historyLimit] { learning_.setHistoryLimit(limits[historyLimit->value()]); };
    connect(historyLimit, &QSlider::valueChanged, &dialog, [=](int i) {
        historyValue->setText(QLocale().toString(limits[i]));
        if (!historyLimit->isSliderDown()) saveLimit();
    });
    connect(historyLimit, &QSlider::sliderReleased, &dialog, saveLimit);
    connect(quizLength, &QSpinBox::valueChanged, &dialog, [this](int value) { learning_.setQuizLength(value); });
    auto refreshPractice = [&] {
        pool = learningPool();
        poolStatus->setText((pool.size() == 1 ? QStringLiteral("%1 word ready · %2") : QStringLiteral("%1 words ready · %2")).arg(pool.size()).arg(randomPool->currentText()));
        quizRight = 0;
        quizTotal = 0;
        populateQuiz();
        nextCard();
        nextScramble();
    };
    connect(randomPool, &QComboBox::currentIndexChanged, &dialog, [&, randomPool](int) {
        learning_.setRandomPool(randomPool->currentData().toString());
        refreshPractice();
    });
    connect(tabs, &QTabWidget::currentChanged, &dialog, [&](int index) { if (index == 2) refreshPractice(); });
    connect(theme, &QComboBox::currentIndexChanged, &dialog, [&, theme](int) { learning_.setTheme(theme->currentData().toString()); applyTheme(); });
    connect(resetStudy, &QToolButton::clicked, &dialog, [&] {
        if (QMessageBox::question(&dialog, QStringLiteral("Reset learning scores?"), QStringLiteral("Clear all scores?"), QMessageBox::Yes | QMessageBox::No, QMessageBox::No) == QMessageBox::Yes) { learning_.clearStudy(); refreshPractice(); }
    });

    connect(&learning_, &LearningStore::synced, &dialog, [&] {
        const auto &prefs = learning_.settings();
        const QSignalBlocker a(theme), b(images), c(rememberHistory), d(historyLimit), e(quizLength), f(randomPool);
        theme->setCurrentIndex(theme->findData(prefs.theme));
        images->setChecked(prefs.onlineImages);
        rememberHistory->setChecked(prefs.historyEnabled);
        historyLimit->setValue(std::lower_bound(std::begin(limits), std::end(limits), prefs.historyLimit) - std::begin(limits));
        historyValue->setText(QLocale().toString(prefs.historyLimit));
        quizLength->setValue(prefs.quizLength);
        randomPool->setCurrentIndex(randomPool->findData(prefs.randomPool));
        populateWords(historyList, learning_.history());
        populateWords(bookmarkList, learning_.bookmarks());
        updateEmptyWordList(historyList, historyEmpty);
        updateEmptyWordList(bookmarkList, bookmarkEmpty);
        updateWordRemoval();
        clearHistory->setEnabled(!learning_.history().isEmpty());
        if (tabs->currentIndex() != 2) refreshPractice();
    });
    auto *buttons = new QDialogButtonBox(QDialogButtonBox::Close, &dialog);
    connect(buttons, &QDialogButtonBox::rejected, &dialog, &QDialog::reject);
    buttons->setObjectName(QStringLiteral("learningDialogButtons"));
    buttons->button(QDialogButtonBox::Close)->setDefault(true);
    layout->addWidget(buttons);
    refreshPractice();
    tabs->setCurrentIndex(std::clamp(tab, 0, tabs->count() - 1));
    const auto fitDialog = [&dialog](const QRect &available) {
        if (!available.isValid()) return;
        const QSize decoration = dialog.frameGeometry().size() - dialog.size();
        const QSize clientBounds(qMax(1, available.width() - qMax(0, decoration.width())),
                                 qMax(1, available.height() - qMax(0, decoration.height())));
        dialog.setMaximumSize(clientBounds);
        dialog.resize(dialog.size().boundedTo(clientBounds));
        const QRect frame = dialog.frameGeometry();
        const QPoint position(qBound(available.left(), frame.left(), qMax(available.left(), available.right() - frame.width() + 1)),
                              qBound(available.top(), frame.top(), qMax(available.top(), available.bottom() - frame.height() + 1)));
        dialog.move(dialog.pos() + position - frame.topLeft());
    };
    QMetaObject::Connection availableConnection, geometryConnection, screenConnection;
    const auto followScreen = [&dialog, &availableConnection, &geometryConnection, fitDialog](QScreen *screen) {
        QObject::disconnect(availableConnection);
        QObject::disconnect(geometryConnection);
        // A removed screen must not leave its old maximum in force.
        dialog.setMaximumSize(QWIDGETSIZE_MAX, QWIDGETSIZE_MAX);
        if (!screen) return;
        availableConnection = connect(screen, &QScreen::availableGeometryChanged, &dialog, fitDialog);
        geometryConnection = connect(screen, &QScreen::geometryChanged, &dialog,
            [current = QPointer<QScreen>(screen), fitDialog] {
                if (current) fitDialog(current->availableGeometry());
            });
        fitDialog(screen->availableGeometry());
    };
    auto disconnectGeometry = qScopeGuard([&] {
        QObject::disconnect(screenConnection);
        QObject::disconnect(availableConnection);
        QObject::disconnect(geometryConnection);
    });
    followScreen(dialog.screen());
    // The actual dialog window is known after show. Follow it when the window
    // moves to another monitor, releasing the old screen's geometry callbacks.
    QTimer::singleShot(0, &dialog, [&dialog, &screenConnection, followScreen] {
        if (auto *window = dialog.windowHandle()) {
            screenConnection = connect(window, &QWindow::screenChanged, &dialog, followScreen);
            followScreen(window->screen());
        }
    });
    dialog.exec();
}
