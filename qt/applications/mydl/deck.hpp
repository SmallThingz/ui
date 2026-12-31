#pragma once
#include <QtWidgets>
#include <smallthingz/chrome.hpp>
#include <smallthingz/pane.hpp>
#include <smallthingz/sharp_style.hpp>
#include <smallthingz/surface_palette.hpp>

namespace mydl {
using namespace smallthingz;

enum Column { File, Progress, Bytes, Rate, Controls };
enum Status { All, Active, Paused, Finished, Failed };

class Transfer final : public QTreeWidgetItem {
public:
  IconButton *action =
      new IconButton("Resume", "media-playback-start", QStyle::SP_MediaPlay);
  IconButton *folder =
      new IconButton("Show files", "folder", QStyle::SP_DirOpenIcon);
  QString message, link, origin;
  void summarize() {
    QStringList parts;
    if (treeWidget()->isColumnHidden(Rate) && status == Active) {
      if (!text(Rate).isEmpty())
        parts << text(Rate);
      auto eta = data(Rate, SummaryDelegate::Subtitle).toString();
      if (!eta.isEmpty())
        parts << eta;
    }
    setData(File, SummaryDelegate::Subtitle,
            parts.isEmpty() ? origin : parts.join("  ·  "));
  }
  Status status = All;
  std::function<void()> changed, dismiss;
  QLabel *state = new QLabel;
  QProgressBar *bar = new QProgressBar;
  bool stopping = false;

  Transfer(QString name, QString source, QString url)
      : link(url), origin(source) {
    name.replace('\n', ' ');
    setText(File, name);
    setToolTip(File, Qt::convertFromPlainText(name));
    setData(File, SummaryDelegate::Subtitle, source);
    auto type =
        QMimeDatabase().mimeTypeForFile(name, QMimeDatabase::MatchExtension);
    auto icon = type.genericIconName();
    if (icon != "audio-x-generic" && icon != "video-x-generic" &&
        icon != "package-x-generic")
      icon = type.inherits("application/x-cd-image") ? "drive-harddisk"
                                                     : "document-properties";
    setIcon(File, systemIcon(*state, icon, QStyle::SP_FileIcon));
    setSizeHint(File, QSize(1, state->fontMetrics().height() * 3 + 10));
    state->setTextFormat(Qt::PlainText);
    state->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    bar->setRange(0, 100);
    bar->setTextVisible(false);
    bar->setFixedHeight(spacing(*state) + 1);
  }
  void mount(QTreeWidget *tree) {
    auto controls = new QWidget;
    auto row = new QHBoxLayout(controls);
    row->setContentsMargins(0, 0, 0, 0);
    row->addWidget(action);
    row->addWidget(folder);
    tree->setItemWidget(this, Controls, controls);
    auto progress = new QWidget;
    auto stack = new QVBoxLayout(progress);
    int gap = spacing(*tree);
    stack->setContentsMargins(gap, 0, 3 * gap, 0);
    stack->setSpacing(gap);
    stack->setAlignment(Qt::AlignVCenter);
    stack->addWidget(state);
    stack->addWidget(bar);
    tree->setItemWidget(this, Progress, progress);
  }
  void pausing() {
    stopping = true;
    state->setText("Pausing…");
    action->setEnabled(false);
    changed();
  }
  void updateState(QString value, QString command, QString saved = {}) {
    message = value;
    auto previous = status;
    status = command == "Pause"   ? Active
             : command == "Clear" ? Finished
             : value == "Paused"  ? Paused
                                  : Failed;
    if (status != Active)
      stopping = false;
    if (status != previous) {
      if (status == Paused) {
        auto muted = state->palette();
        muted.setColor(QPalette::Highlight,
                       ChromePalette::mix(muted.base().color(),
                                          muted.text().color(), .47));
        bar->setPalette(muted);
      } else
        bar->setPalette(QPalette());
      const auto label = status == Active     ? "Pause"
                         : status == Finished ? "Clear from list"
                         : status == Failed   ? "Retry"
                                              : "Resume";
      action->setAccessibleName(label);
      action->setToolTip(label);
      action->setText(label);
      if (status == Active)
        action->setSymbol("media-playback-pause", QStyle::SP_MediaPause);
      else if (status == Finished)
        action->setSymbol("window-close", QStyle::SP_DialogCloseButton);
      else if (status == Failed)
        action->setSymbol("view-refresh", QStyle::SP_BrowserReload);
      else
        action->setSymbol("media-playback-start", QStyle::SP_MediaPlay);
      action->setEnabled(true);
    }
    auto detail = saved.isEmpty() ? value : saved;
    static const QRegularExpression units(R"((\d)([KMGTPE]?i?B)\b)");
    detail.replace(units, R"(\1 \2)");
    const auto fields = detail.split("  ·  ");
    QString rate, eta;
    for (auto field : fields) {
      if (field.endsWith("/s"))
        rate = field;
      if (field.endsWith(" left"))
        eta = field;
    }
    setText(Rate, rate);
    setData(Rate, SummaryDelegate::Subtitle, eta);
    summarize();
    auto size = fields.first().section('(', 0, 0).trimmed();
    if (size.contains('/') || (!saved.isEmpty() && status == Finished)) {
      auto parts = size.split('/');
      setText(Bytes, parts.first());
      setData(Bytes, SummaryDelegate::Subtitle,
              parts.size() > 1 ? "of " + parts.last() : QString());
    }
    static const QRegularExpression percent("(\\d+)%");
    auto match = percent.match(fields.first());
    if (match.hasMatch())
      bar->setValue(match.captured(1).toInt());
    bool measured = bar->value() >= 0;
    if (status == Finished) {
      if (saved.isEmpty() &&
          !data(Bytes, SummaryDelegate::Subtitle).toString().isEmpty())
        setText(Bytes,
                data(Bytes, SummaryDelegate::Subtitle).toString().mid(3));
      setData(Bytes, SummaryDelegate::Subtitle, QString());
    }
    bar->setVisible(measured && (status == Active || status == Paused));
    auto caption = stopping ? QString("Pausing…")
                   : status == Active && match.hasMatch()
                       ? QString("Downloading")
                       : value;
    if (measured && (status == Active || status == Paused) && !stopping)
      caption += "  " + QString::number(bar->value()) + "%";
    if (status == Failed && caption.startsWith("Stopped"))
      caption.replace(0, 7, "Failed");
    state->setText(caption);
    state->setToolTip(
        Qt::convertFromPlainText(status == Failed ? caption : value));
    if (previous != status)
      changed();
  }
};

class Deck final : public QWidget {
  QTreeWidget *tree = new QTreeWidget, *filters = new QTreeWidget;
  QLineEdit *find = new QLineEdit;
  QLabel *notice = new QLabel, *empty = new QLabel;
  QWidget *welcome = new QWidget;
  QComboBox *narrow = new QComboBox;
  Pane *sidebar, *queue;
  IconButton *bulk;
  bool showingQueue = false;
  IconButton *pauseAll, *resumeAll, *clearAll;
  QList<Transfer *> items;
  QStringList names = {"All downloads", "Downloading", "Paused", "Completed",
                       "Failed"};
  bool queued = false;
  void requestRefresh() {
    if (queued)
      return;
    queued = true;
    QTimer::singleShot(0, this, [this] {
      queued = false;
      refresh();
    });
  }
  void refresh() {
    int counts[5] = {}, visible = 0;
    bool pause = false, resume = false, clear = false;
    auto filter = filters->indexOfTopLevelItem(filters->currentItem());
    for (auto item : items) {
      ++counts[All];
      ++counts[item->status];
      bool show = (filter <= 0 || filter == item->status) &&
                  (item->text(File) + " " + item->origin)
                      .contains(find->text(), Qt::CaseInsensitive);
      item->setHidden(!show);
      if (!show)
        continue;
      ++visible;
      pause |= item->status == Active && !item->stopping;
      resume |= item->status == Paused || item->status == Failed;
      clear |= item->status == Finished;
    }
    for (int i = 0; i < 5; ++i)
      filters->topLevelItem(i)->setText(
          1, counts[i] ? QString::number(counts[i]) : QString());
    bool scoped = filter > 0 || !find->text().isEmpty();
    pauseAll->setText(scoped ? "Pause visible" : "Pause all");
    resumeAll->setText(scoped ? "Resume visible" : "Resume all");
    pauseAll->setEnabled(pause);
    resumeAll->setEnabled(resume);
    clearAll->setEnabled(clear);
    empty->setText(!find->text().isEmpty() ? "No matching downloads"
                                           : "No downloads in this view");
    empty->setVisible(!visible && !items.isEmpty());
    welcome->setVisible(items.isEmpty());
    tree->setHeaderHidden(items.isEmpty());
    if (showingQueue != !items.isEmpty()) {
      showingQueue = !items.isEmpty();
      layoutColumns();
    }
  }
  void batch(Status status) {
    const auto snapshot = items;
    for (auto item : snapshot)
      if (!item->isHidden() && (item->status == status ||
                                (status == Paused && item->status == Failed)))
        item->action->click();
  }
  void layoutColumns() {
    auto unit = fontMetrics().height();
    bool wide = width() >= unit * 57;
    sidebar->setVisible(showingQueue && wide);
    narrow->setVisible(showingQueue && !wide);
    find->setVisible(showingQueue);
    queue->setTitle(showingQueue ? "Queue" : "");
    queue->header()->itemAt(0)->widget()->setVisible(showingQueue);
    for (auto button : {pauseAll, resumeAll, clearAll})
      button->setVisible(showingQueue && wide);
    bulk->setVisible(showingQueue && !wide);
    bool previous = tree->isColumnHidden(Rate);
    tree->setColumnHidden(Bytes, width() < unit * 44);
    tree->setColumnHidden(Rate, width() < unit * 37);
    tree->setColumnWidth(Progress, unit * 11);
    tree->setColumnWidth(Bytes, unit * 7);
    tree->setColumnWidth(Rate, unit * 7);
    tree->setColumnWidth(Controls, unit * 5);
    if (previous != tree->isColumnHidden(Rate))
      for (auto item : items)
        item->summarize();
    tree->doItemsLayout();
  }

  void styleFields() {
    auto p = palette();
    p.setColor(QPalette::PlaceholderText,
               ChromePalette::mix(p.base().color(), p.text().color(), .75));
    address->setPalette(p);
    p.setColor(QPalette::Base, surface(p, Surface::Side));
    find->setPalette(p);
  }

protected:
  void changeEvent(QEvent *event) override {
    QWidget::changeEvent(event);
    if (event->type() == QEvent::PaletteChange)
      styleFields();
  }
  void resizeEvent(QResizeEvent *event) override {
    QWidget::resizeEvent(event);
    layoutColumns();
  }
  void dragEnterEvent(QDragEnterEvent *event) override {
    if (event->mimeData()->hasUrls() || event->mimeData()->hasText())
      event->acceptProposedAction();
  }
  void dropEvent(QDropEvent *event) override {
    auto data = event->mimeData();
    address->setText(data->urls().isEmpty()
                         ? data->text()
                         : data->urls().first().toString(QUrl::FullyEncoded));
    address->setFocus();
    event->acceptProposedAction();
  }

public:
  QLineEdit *address = new QLineEdit;
  QComboBox *lanes = new QComboBox;
  QSpinBox *limit = new QSpinBox;
  QCheckBox *unpack = new QCheckBox("Extract archives");
  QPushButton *start = new QPushButton("Download");
  IconButton *downloads =
      new IconButton("Open downloads", "folder", QStyle::SP_DirOpenIcon);
  Deck() {
    auto unit = fontMetrics().height(), gap = spacing(*this);
    setWindowTitle("mydl");
    resize(unit * 69, unit * 37);
    setMinimumSize(unit * 33, unit * 19);
    setAcceptDrops(true);
    auto root = new QVBoxLayout(this);
    root->setContentsMargins(0, 0, 0, 0);
    root->setSpacing(0);
    auto top = new Panel(Surface::Chrome);
    auto bar = new QHBoxLayout;
    bar->setContentsMargins(2 * gap, gap, 2 * gap, gap);
    auto mark = new QLabel;
    mark->setPixmap(windowIcon().pixmap(2 * unit, 2 * unit));
    bar->addWidget(mark);
    address->setPlaceholderText("Paste a URL or magnet link");
    address->setAccessibleName("Download address");
    address->setClearButtonEnabled(true);
    address->setMinimumHeight(2 * unit);
    address->setAcceptDrops(false);
    bar->addWidget(address, 1);
    auto torrent = new IconButton("Open torrent file", "document-new",
                                  QStyle::SP_FileIcon);
    auto options = new IconButton("Download options", "preferences-system",
                                  QStyle::SP_FileDialogDetailedView);
    options->setCheckable(true);
    bar->addWidget(torrent);
    bar->addWidget(options);
    start->setProperty("smallthingzPrimary", true);
    start->setMinimumHeight(2 * unit);
    start->setEnabled(false);
    bar->addWidget(start);
    top->box()->addLayout(bar);
    auto advanced = new QWidget;
    auto row = new QHBoxLayout(advanced);
    row->setContentsMargins(2 * gap, 0, 2 * gap, gap);
    for (int n : {1, 2, 4, 8, 16})
      lanes->addItem(
          QString::number(n) + (n == 1 ? " connection" : " connections"), n);
    lanes->setCurrentIndex(2);
    lanes->setAccessibleName("Maximum connections");
    limit->setRange(0, 9999999);
    limit->setSuffix(" KiB/s");
    limit->setSpecialValueText("Unlimited");
    limit->setAccessibleName("Speed limit");
    limit->setToolTip("Speed limit in KiB/s · 0 for unlimited");
    row->addStretch();
    row->addWidget(lanes);
    row->addWidget(limit);
    row->addWidget(unpack);
    advanced->hide();
    top->box()->addWidget(advanced);
    notice->hide();
    notice->setWordWrap(true);
    top->box()->addWidget(notice);
    root->addWidget(top);
    connect(options, &QAbstractButton::toggled, advanced, &QWidget::setVisible);
    connect(torrent, &QAbstractButton::clicked, this, [this] {
      auto path = QFileDialog::getOpenFileName(this, "Open torrent", {},
                                               "Torrents (*.torrent)");
      if (!path.isEmpty())
        address->setText(
            QUrl::fromLocalFile(path).toString(QUrl::FullyEncoded));
    });
    connect(address, &QLineEdit::textChanged, this, [this](QString text) {
      notice->hide();
      auto url = QUrl(text.trimmed(), QUrl::StrictMode);
      bool valid =
          text.trimmed().toUtf8().size() <= 16384 && url.isValid() &&
          ((QStringList{"http", "https", "ftp", "sftp", "dav", "davs"}.contains(
                url.scheme()) &&
            !url.host().isEmpty()) ||
           (url.scheme() == "magnet" && QUrlQuery(url).hasQueryItem("xt")) ||
           (url.isLocalFile() &&
            url.path().endsWith(".torrent", Qt::CaseInsensitive)));
      start->setEnabled(valid);
    });
    connect(address, &QLineEdit::returnPressed, start, &QPushButton::click);
    auto body = new QHBoxLayout;
    body->setSpacing(0);
    root->addLayout(body, 1);
    tree->setHeader(new FlatHeader(tree));
    for (auto view : {tree, filters}) {
      useSlimBar(view->verticalScrollBar());
      compact(*view);
      view->setFrameShape(QFrame::NoFrame);
      view->setRootIsDecorated(false);
      view->setUniformRowHeights(true);
      view->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
      view->header()->setStretchLastSection(false);
      view->header()->setDefaultAlignment(Qt::AlignLeft | Qt::AlignVCenter);
      view->setSelectionMode(QAbstractItemView::NoSelection);
    }
    filters->setColumnCount(2);
    filters->setHeaderHidden(true);
    filters->setSelectionMode(QAbstractItemView::SingleSelection);
    filters->header()->setSectionResizeMode(0, QHeaderView::Stretch);
    filters->setColumnWidth(1, unit * 2 + gap);
    filters->viewport()->setAutoFillBackground(false);
    QStringList icons = {"view-list-details", "download",
                         "media-playback-pause", "emblem-ok", "dialog-warning"};
    for (int i = 0; i < 5; i++) {
      auto entry = new QTreeWidgetItem(filters, {names[i]});
      entry->setIcon(0, systemIcon(*this, icons[i], QStyle::SP_FileIcon));
      entry->setSizeHint(0, QSize(1, unit * 2 + gap));
      entry->setTextAlignment(1, Qt::AlignRight | Qt::AlignVCenter);
    }
    filters->setCurrentItem(filters->topLevelItem(0));
    sidebar = new Pane("Library", filters);
    sidebar->setFixedWidth(unit * 12);
    sidebar->header()->setContentsMargins(gap, gap, gap, gap);

    body->addWidget(sidebar);
    tree->setHeaderLabels({"File", "Status", "Size", "Speed", ""});
    tree->header()->setSectionResizeMode(File, QHeaderView::Stretch);
    tree->header()->setSectionsMovable(false);
    tree->setAlternatingRowColors(true);
    for (int i : {File, Bytes, Rate})
      tree->setItemDelegateForColumn(i, new SummaryDelegate(tree));
    queue = new Pane("Queue", tree, this, Surface::Content);
    body->addWidget(queue, 1);
    auto tools = queue->header();
    tools->setContentsMargins(gap, gap, gap, gap);
    find->setPlaceholderText("Search downloads");
    styleFields();
    find->setAccessibleName("Search downloads");
    find->setClearButtonEnabled(true);
    find->addAction(
        systemIcon(*this, "edit-find", QStyle::SP_FileDialogContentsView),
        QLineEdit::LeadingPosition);
    find->setMinimumWidth(10 * unit);
    find->setMaximumWidth(16 * unit);
    find->setMinimumHeight(2 * unit);
    sidebar->header()->addStrut(find->sizeHint().height());
    narrow->setAccessibleName("Filter downloads");
    narrow->addItems(names);
    tools->addWidget(narrow);
    tools->addWidget(find, 1);
    bar->addWidget(downloads);
    pauseAll = new IconButton("Pause visible downloads", "media-playback-pause",
                              QStyle::SP_MediaPause);
    resumeAll = new IconButton("Resume visible downloads",
                               "media-playback-start", QStyle::SP_MediaPlay);
    clearAll = new IconButton("Clear completed from view", "window-close",
                              QStyle::SP_DialogCloseButton);
    pauseAll->setText("Pause all");
    resumeAll->setText("Resume all");
    clearAll->setText("Clear completed");
    bulk = new IconButton("Batch", "view-list-details",
                          QStyle::SP_FileDialogListView);
    bulk->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
    auto menu = new ChromeMenu(bulk);
    connect(bulk, &QAbstractButton::clicked, menu, [this, menu] {
      menu->popup(bulk->mapToGlobal(QPoint(0, bulk->height())));
    });
    tools->addWidget(bulk);
    for (auto button : {pauseAll, resumeAll, clearAll}) {
      button->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
      tools->addWidget(button);
      auto entry = menu->addAction(button->icon(), button->text(), button,
                                   &QAbstractButton::click);
      connect(menu, &QMenu::aboutToShow, entry, [entry, button] {
        entry->setEnabled(button->isEnabled());
        entry->setText(button->text());
      });
    }
    connect(pauseAll, &QAbstractButton::clicked, this,
            [this] { batch(Active); });
    connect(resumeAll, &QAbstractButton::clicked, this,
            [this] { batch(Paused); });
    connect(clearAll, &QAbstractButton::clicked, this,
            [this] { batch(Finished); });
    connect(find, &QLineEdit::textChanged, this, [this] { refresh(); });
    connect(filters, &QTreeWidget::currentItemChanged, this, [this] {
      narrow->setCurrentIndex(
          filters->indexOfTopLevelItem(filters->currentItem()));
      refresh();
    });
    connect(narrow, &QComboBox::activated, this, [this](int i) {
      filters->setCurrentItem(filters->topLevelItem(i));
    });
    tree->setAccessibleName("Transfers");
    filters->setAccessibleName("Download status");
    auto blank = new QVBoxLayout(tree->viewport());
    blank->addWidget(empty, 0, Qt::AlignCenter);
    auto hint = new QVBoxLayout(welcome);
    hint->setSpacing(3 * gap);
    auto title = new QLabel("Drop a link or torrent here");
    auto heading = font();
    heading.setBold(true);
    heading.setPointSizeF(fontInfo().pointSizeF() * 1.25);
    title->setFont(heading);
    hint->addWidget(title, 0, Qt::AlignCenter);
    auto paste = new IconButton("Paste link", "edit-copy", QStyle::SP_FileIcon);
    paste->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
    hint->addWidget(paste, 0, Qt::AlignCenter);
    connect(paste, &QAbstractButton::clicked, this, [this] {
      address->setText(QApplication::clipboard()->text().trimmed());
      address->setFocus();
    });
    blank->addWidget(welcome, 0, Qt::AlignCenter);
    blank->setContentsMargins(0, 0, 0, 2 * unit);
    empty->setForegroundRole(QPalette::PlaceholderText);
    actionsFor (*this)(nullptr, "Search", QKeySequence::Find, [this] {
      find->setFocus();
      find->selectAll();
    });
    actionsFor (*this)(nullptr, "Address", QKeySequence("Ctrl+L"), [this] {
      address->setFocus();
      address->selectAll();
    });
    tree->setContextMenuPolicy(Qt::CustomContextMenu);
    connect(
        tree, &QWidget::customContextMenuRequested, this, [this](QPoint pos) {
          auto item = static_cast<Transfer *>(tree->itemAt(pos));
          if (!item)
            return;
          ChromeMenu menu(this);
          menu.addAction(item->action->icon(), item->action->text(),
                         item->action, &QAbstractButton::click);
          menu.addAction(downloads->icon(), "Show files", item->folder,
                         &QAbstractButton::click);
          menu.addAction(systemIcon(*this, "edit-copy", QStyle::SP_FileIcon),
                         "Copy link", [link = item->link] {
                           QApplication::clipboard()->setText(link);
                         });
          if (item->dismiss &&
              (item->status == Paused || item->status == Failed)) {
            menu.addAction(
                systemIcon(*this, "window-close", QStyle::SP_DialogCloseButton),
                "Remove from list (keep files)", item->dismiss);
          }
          menu.exec(tree->viewport()->mapToGlobal(pos));
        });
    refresh();
  }
  void error(QString message) {
    notice->setText(message);
    notice->show();
    address->setFocus();
  }
  void resetFilter() {
    filters->setCurrentItem(filters->topLevelItem(0));
    find->clear();
  }
  Transfer *add(QString name, QString source, QString link) {
    auto item = new Transfer(name, source, link);
    item->changed = [this] { requestRefresh(); };
    items.prepend(item);
    tree->insertTopLevelItem(0, item);
    item->mount(tree);
    return item;
  }
  void remove(Transfer *item) {
    items.removeOne(item);
    delete item;
    requestRefresh();
  }
};
} // namespace mydl
