#pragma once
#include "dialog.hpp"
#include <QtWidgets>
#include <smallthingz/chrome.hpp>
#include <smallthingz/desktop_theme.hpp>
#include <smallthingz/pane.hpp>
#include <smallthingz/sharp_style.hpp>
#include <smallthingz/surface_palette.hpp>
namespace mydl {
class Transfer final : public QTreeWidgetItem {
public:
  Button *action = new Button("Resume", Play);
  Button *folder = new Button("Show files", Folder);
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
  int percent = -1;
  qint64 created = 0;
  bool operator<(const QTreeWidgetItem &other) const override {
    auto &rhs = static_cast<const Transfer &>(other);
    if (treeWidget()->sortColumn() == File)
      return text(File).compare(rhs.text(File), Qt::CaseInsensitive) < 0;
    return created < rhs.created;
  }
  bool stopping = false;

  Transfer(QString name, QString source, QString url)
      : link(url), origin(source) {
    name.replace('\n', ' ');
    setText(File, name);
    setToolTip(File, Qt::convertFromPlainText(name));
    setData(File, SummaryDelegate::Subtitle, source);
    auto type =
        QMimeDatabase().mimeTypeForFile(name, QMimeDatabase::MatchExtension);
    auto family = type.genericIconName();
    setData(File, Kind,
            type.inherits("application/x-cd-image") ? Disc
            : family == "audio-x-generic"           ? Audio
            : family == "video-x-generic"           ? Film
            : family == "image-x-generic"           ? Photo
            : family == "package-x-generic"         ? Box
                                                    : Page);
  }
  void mount(QTreeWidget *tree) {
    auto controls = new QWidget;
    auto row = new QHBoxLayout(controls);
    row->setContentsMargins(0, 0, 0, 0);
    row->setSpacing(1);
    row->addStretch();
    row->addWidget(action);
    row->addWidget(folder);
    tree->setItemWidget(this, Controls, controls);
  }
  void pausing() {
    stopping = true;
    setText(Progress, "Pausing…");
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
      setData(Progress, Kind, status);
      const auto label = status == Active     ? "Pause"
                         : status == Finished ? "Clear from list"
                         : status == Failed   ? "Retry"
                                              : "Resume";
      action->setAccessibleName(label);
      action->setToolTip(label);
      action->setText(label);
      action->shape = status == Active     ? Halt
                      : status == Finished ? Close
                      : status == Failed   ? Retry
                                           : Play;
      action->setVisible(status != Finished);
      action->update();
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
    if (status != Active) {
      rate.clear();
      eta.clear();
    }
    bool rateChanged = rate != text(Rate);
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
    static const QRegularExpression percentPattern("(\\d+)%");
    auto match = percentPattern.match(fields.first());
    if (match.hasMatch())
      percent = match.captured(1).toInt();
    setData(Progress, Percent, percent);
    if (status == Finished) {
      if (saved.isEmpty() &&
          !data(Bytes, SummaryDelegate::Subtitle).toString().isEmpty())
        setText(Bytes,
                data(Bytes, SummaryDelegate::Subtitle).toString().mid(3));
      setData(Bytes, SummaryDelegate::Subtitle, QString());
    }
    auto caption = stopping                           ? QString("Pausing…")
                   : status == Active && percent >= 0 ? QString("Downloading")
                   : status == Failed                 ? QString("Failed")
                                                      : value;
    setText(Progress, caption);
    setData(Progress, SummaryDelegate::Subtitle,
            status == Failed ? value.section(" · ", 1) : QString());
    setToolTip(Progress, Qt::convertFromPlainText(value));
    if (previous != status || rateChanged)
      changed();
  }
};

class Deck final : public QWidget {
  QTreeWidget *tree = new QTreeWidget;
  QLineEdit *find = new QLineEdit;
  QLabel *notice = new QLabel, *empty = new QLabel, *speed = new QLabel,
         *selection = new QLabel, *art = new QLabel;
  QWidget *welcome = new QWidget, *sidebar = new QWidget, *tools = new QWidget,
          *toolbar = new QWidget;
  Dialog *composer, *preferences, *overrides;
  QStackedLayout *feedback = new QStackedLayout;
  QAction *searchIcon, *addressIcon, *pasteAction;
  Button *settings = new Button("Settings", Settings);
  QVBoxLayout *content;
  Button *narrow = new Button("Filter downloads", Library),
         *bulk = new Button("Actions", More),
         *sort = new Button("Sort downloads", Sort);
  Button *create = new Button("New download", Add, true, true),
         *torrent = new Button("Open torrent", Torrent);
  Button *pauseAll = new Button("Pause visible downloads", Halt),
         *resumeAll = new Button("Resume / retry visible downloads", Play),
         *clearAll = new Button("Clear completed from view", Broom),
         *cancelSelection = new Button("Clear selection", Close);
  QList<Category *> categories;
  QList<Transfer *> items;
  QStringList names = {"All downloads", "Downloading", "Paused", "Completed",
                       "Failed"};
  int filter = 0;
  bool queued = false;
  qint64 serial = 0;
  void requestRefresh() {
    if (queued)
      return;
    queued = true;
    QTimer::singleShot(0, this, [this] {
      queued = false;
      refresh();
    });
  }
  void choose(int i) {
    filter = i;
    categories[i]->setChecked(true);
    narrow->shape = Glyph(i);
    narrow->setToolTip(names[i]);
    narrow->update();
    refresh();
  }
  void refresh() {
    int counts[5] = {}, visible = 0;
    double bytes = 0;
    for (auto item : items) {
      counts[All]++;
      counts[item->status]++;
      bool show = (!filter || filter == item->status) &&
                  (item->text(File) + " " + item->origin)
                      .contains(find->text(), Qt::CaseInsensitive);
      if (!show)
        item->setSelected(false);
      if (show == item->isHidden())
        item->setHidden(!show);
      visible += show;
      QString rate = item->text(Rate);
      if (!rate.isEmpty()) {
        int exponent =
            QString("BKMGTPE").indexOf(rate.section(' ', 1, 1).left(1));
        bytes += rate.section(' ', 0, 0).toDouble() *
                 std::pow(1024, qMax(0, exponent));
      }
    }
    for (int i = 0; i < 5; ++i) {
      auto category = categories[i];
      category->count = counts[i];
      category->update();
    }
    auto total = QLocale().formattedDataSize(qint64(bytes), 1) + "/s";
    speed->setText("↓  " + total);
    speed->setVisible(bytes > 0);
    auto selected = tree->selectedItems().size();
    selection->setText(QString("%1 selected").arg(selected));
    bool pause = false, resume = false, clear = false;
    for (auto item : items)
      if (!item->isHidden() && (!selected || item->isSelected())) {
        pause |= item->status == Active && !item->stopping;
        resume |= item->status == Paused || item->status == Failed;
        clear |= item->status == Finished;
      }
    pauseAll->setEnabled(pause);
    resumeAll->setEnabled(resume);
    clearAll->setEnabled(clear);
    pauseAll->setToolTip(selected ? "Pause selected"
                                  : "Pause visible downloads");
    resumeAll->setToolTip(selected ? "Resume / retry selected"
                                   : "Resume / retry visible downloads");
    clearAll->setToolTip(selected ? "Clear completed from selection"
                                  : "Clear completed from view");
    for (auto button : {pauseAll, resumeAll, clearAll})
      button->setAccessibleName(button->toolTip());
    empty->setText(find->text().isEmpty() ? "No downloads in this view"
                                          : "No matching downloads");
    empty->setVisible(!visible && !items.isEmpty());
    layoutColumns();
  }
  void batch(Status status) {
    auto snapshot = items;
    bool selected = !tree->selectedItems().isEmpty();
    for (auto item : snapshot)
      if (!item->isHidden() && (!selected || item->isSelected()) &&
          (item->status == status ||
           (status == Paused && item->status == Failed)))
        item->action->click();
  }
  void layoutColumns() {
    bool populated = !items.isEmpty(), wide = width() >= 940;
    bool selected = !tree->selectedItems().isEmpty();
    sidebar->setVisible(populated && wide);
    tools->setVisible(populated);
    welcome->setVisible(!populated);
    tree->setVisible(populated);
    narrow->setVisible(!wide);
    selection->setVisible(selected);
    cancelSelection->setVisible(selected);
    sort->setVisible(wide || !selected);
    auto preferred = pauseAll->isEnabled() ? pauseAll : resumeAll;
    for (auto button : {pauseAll, resumeAll, clearAll})
      button->setVisible(
          wide || (selected && button == preferred && button->isEnabled()));
    bulk->setVisible(!wide);
    create->setToolButtonStyle(width() >= 1040 ? Qt::ToolButtonTextBesideIcon
                                               : Qt::ToolButtonIconOnly);
    create->setFixedSize(create->sizeHint());
    torrent->setVisible(width() >= 750);
    find->setVisible(!selected || width() >= 800);
    find->setPlaceholderText(width() >= 1160 ? "Search downloads" : "Search");
    content->setContentsMargins(wide ? 26 : 12, 0, wide ? 20 : 12, 0);
    bool previous = tree->isColumnHidden(Rate);
    int available = width() - (wide ? 270 : 24);
    tree->setColumnHidden(Bytes, available < 760);
    tree->setColumnHidden(Rate, available < 635);
    tree->setColumnWidth(Progress, available < 610 ? 140 : 196);
    tree->setColumnWidth(Bytes, 106);
    tree->setColumnWidth(Rate, 105);
    tree->setColumnWidth(Controls, 80);
    if (previous != tree->isColumnHidden(Rate))
      for (auto item : items)
        item->summarize();
  }
  void styleFields() {
    Colors c(palette());
    auto fill = [](QWidget *w, QColor bg, QColor fg) {
      QPalette p = w->palette();
      p.setColor(QPalette::Window, bg);
      p.setColor(QPalette::WindowText, fg);
      w->setPalette(p);
      w->setAutoFillBackground(true);
    };
    fill(sidebar, c.panel, c.ink);
    fill(toolbar, c.panel, c.ink);
    searchIcon->setIcon(QIcon(symbol(Search, c.soft)));
    addressIcon->setIcon(QIcon(symbol(Link, c.accent)));
    pasteAction->setIcon(QIcon(symbol(Clipboard, c.accent)));
    QPalette p = palette();
    p.setColor(QPalette::Base, c.canvas);
    p.setColor(QPalette::Text, c.ink);
    tree->setPalette(p);
    tree->verticalScrollBar()->setStyleSheet(
        QString("QScrollBar:vertical "
                "{width:8px;background:%1;border:none;margin:0;}"
                "QScrollBar::handle:vertical "
                "{background:%2;min-height:30px;border-radius:3px;margin:1px;}"
                "QScrollBar::handle:vertical:hover {background:%3;}"
                "QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical "
                "{height:0;}"
                "QScrollBar::add-page:vertical,QScrollBar::sub-page:vertical "
                "{background:none;}")
            .arg(c.canvas.name(), mix(c.canvas, c.accent, .32).name(),
                 c.accent.name()));
    for (auto e : {address, find}) {
      e->setStyleSheet(QString("QLineEdit {background:%1;color:%2;border:1px "
                               "solid transparent;border-radius:9px;padding:0 "
                               "9px;} QLineEdit:focus {border-color:%3;}")
                           .arg(c.field.name(), c.ink.name(), c.accent.name()));
      e->setFont(type(font(), 14));
      auto pal = e->palette();
      pal.setColor(QPalette::PlaceholderText, c.soft);
      e->setPalette(pal);
    }
    auto style = QString("background:%1;color:%2;border:none;border-radius:7px;"
                         "padding:5px 9px;")
                     .arg(c.field.name(), c.ink.name());
    for (auto combo : {lanes, jobLanes, appearance})
      combo->setStyleSheet(
          "QComboBox {" + style +
          "} QComboBox::drop-down {border:none;width:22px;} "
          "QComboBox::down-arrow "
          "{width:14px;height:14px;image:url(:/chevron.svg);}");
    for (auto spin : {limit, jobLimit})
      spin->setStyleSheet("QSpinBox {" + style + "}");
    speed->setStyleSheet("color:" + c.accent.name());
    notice->setStyleSheet("color:" + c.red.name());
    for (auto l : findChildren<QLabel *>())
      if (l != speed && l != notice)
        l->setStyleSheet(
            "color:" + (l->property("muted").toBool() ? c.soft : c.ink).name());
  }
  void newDownload() {
    if (!composer->isVisible()) {
      jobLanes->setCurrentIndex(lanes->currentIndex());
      jobLimit->setValue(limit->value());
      jobUnpack->setChecked(unpack->isChecked());
    }
    composer->present(544);
    address->setFocus();
    address->selectAll();
  }
  void openTorrent() {
    auto path = QFileDialog::getOpenFileName(
        composer->isVisible() ? static_cast<QWidget *>(composer) : this,
        "Open torrent", {}, "Torrents (*.torrent)");
    if (!path.isEmpty())
      prefill(QUrl::fromLocalFile(path).toString(QUrl::FullyEncoded));
  }
  ChromeMenu *menuFor(Button *b) {
    auto menu = new ChromeMenu(b);
    connect(b, &QAbstractButton::clicked, menu,
            [menu, b] { menu->popup(b->mapToGlobal(QPoint(0, b->height()))); });
    return menu;
  }

protected:
  void paintEvent(QPaintEvent *) override {
    QPainter p(this);
    p.fillRect(rect(), Colors(palette()).canvas);
  }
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
    if (data->urls().size() > 1) {
      address->clear();
      error("Add one link or torrent at a time.");
    } else
      prefill(data->urls().isEmpty()
                  ? data->text()
                  : data->urls().first().toString(QUrl::FullyEncoded));
    event->acceptProposedAction();
  }

public:
  QLineEdit *address = new QLineEdit;
  QComboBox *lanes = new QComboBox, *appearance = new QComboBox;
  QSpinBox *limit = new QSpinBox;
  QCheckBox *unpack = new Switch;
  QComboBox *jobLanes = new QComboBox;
  QSpinBox *jobLimit = new QSpinBox;
  QCheckBox *jobUnpack = new Switch;
  Button *start = new Button("Start", Arrow, true, true);
  Button *downloads = new Button("Open downloads folder", Folder);
  bool extracting() const {
    return jobUnpack->isChecked() && jobUnpack->isEnabled();
  }
  void prefill(QString text) {
    if (text.trimmed().contains('\n')) {
      address->clear();
      error("Add one link or torrent at a time.");
      return;
    }
    address->setText(text.trimmed());
    newDownload();
  }
  void submitted() {
    address->clear();
    composer->accept();
  }
  Deck() {
    auto family = font();
    family.setFamilies({"Adwaita Sans", "Noto Sans", font().family()});
    setFont(type(family, 14));
    setWindowTitle("mydl");
    resize(1160, 670);
    setMinimumSize(510, 456);
    setAcceptDrops(true);
    auto frame = new QVBoxLayout(this);
    frame->setContentsMargins(0, 0, 0, 0);
    frame->setSpacing(0);
    frame->addWidget(toolbar);
    auto root = new QHBoxLayout;
    frame->addLayout(root, 1);
    root->setContentsMargins(0, 0, 0, 0);
    root->setSpacing(0);
    auto nav = new QVBoxLayout(sidebar);
    nav->setContentsMargins(14, 21, 14, 20);
    nav->setSpacing(4);
    sidebar->setFixedWidth(222);
    auto brand = new QHBoxLayout;
    auto header = new QHBoxLayout(toolbar);
    header->setContentsMargins(16, 10, 14, 10);
    toolbar->setFixedHeight(60);
    header->setSpacing(6);
    header->addLayout(brand);
    brand->setContentsMargins(0, 0, 8, 0);
    brand->setSpacing(10);
    auto mark = new QLabel;
    mark->setPixmap(windowIcon().pixmap(32));
    auto name = new QLabel("mydl");
    name->setFont(type(font(), 22, QFont::Bold));
    brand->addWidget(mark);
    brand->addWidget(name);
    header->addWidget(tools, 1);
    header->addStretch();
    header->addWidget(downloads);
    header->addWidget(settings);
    auto navMenu = menuFor(narrow);
    for (int i = 0; i < 5; ++i) {
      auto category = new Category(i, names[i]);
      categories.append(category);
      nav->addWidget(category);
      connect(category, &QAbstractButton::clicked, this,
              [this, i] { choose(i); });
      navMenu->addAction(names[i], category, &QAbstractButton::click);
    }
    categories[0]->setChecked(true);
    nav->addStretch();
    speed->setFont(type(font(), 19, QFont::DemiBold));
    speed->setMargin(12);
    speed->setToolTip("Total download speed");
    nav->addWidget(speed);

    root->addWidget(sidebar);
    content = new QVBoxLayout;
    content->setSpacing(0);
    root->addLayout(content, 1);
    auto bar = new QHBoxLayout(tools);
    bar->setContentsMargins(0, 0, 0, 0);
    bar->setSpacing(5);
    bar->addWidget(narrow);
    find->setPlaceholderText("Search downloads");
    find->setAccessibleName("Search downloads");
    find->setClearButtonEnabled(true);
    find->setFixedHeight(39);
    find->setMinimumWidth(80);
    find->setMaximumWidth(280);
    searchIcon = find->addAction(QIcon(symbol(Search, Colors(palette()).soft)),
                                 QLineEdit::LeadingPosition);
    bar->addWidget(find, 4);
    bar->addStretch(1);
    bar->addWidget(selection);
    bar->addWidget(cancelSelection);
    bar->addWidget(sort);
    auto sortMenu = menuFor(sort);
    auto order = new QActionGroup(sortMenu);
    for (auto label : {"Newest first", "Oldest first", "File name"}) {
      auto entry = order->addAction(sortMenu->addAction(label));
      entry->setCheckable(true);
      if (order->actions().size() == 1)
        entry->setChecked(true);
    }
    connect(order, &QActionGroup::triggered, this, [this, order](QAction *a) {
      int index = order->actions().indexOf(a);
      tree->sortItems(index == 2 ? File : Controls,
                      index == 0 ? Qt::DescendingOrder : Qt::AscendingOrder);
      tree->setSortingEnabled(true);
      tree->header()->setSectionsClickable(false);
    });
    auto menu = menuFor(bulk);
    for (auto button : {pauseAll, resumeAll, clearAll}) {
      bar->addWidget(button);
      auto a = menu->addAction(button->image(), button->text(), button,
                               &QAbstractButton::click);
      connect(menu, &QMenu::aboutToShow, a, [a, button] {
        a->setEnabled(button->isEnabled());
        a->setText(button->toolTip());
      });
    }
    bar->addWidget(bulk);
    bar->addWidget(torrent);
    bar->addWidget(create);
    connect(create, &QAbstractButton::clicked, this, &Deck::newDownload);
    connect(torrent, &QAbstractButton::clicked, this, &Deck::openTorrent);
    connect(cancelSelection, &QAbstractButton::clicked, tree,
            &QTreeWidget::clearSelection);
    connect(tree, &QTreeWidget::itemSelectionChanged, this,
            [this] { requestRefresh(); });
    connect(find, &QLineEdit::textChanged, this, [this] { refresh(); });
    connect(pauseAll, &QAbstractButton::clicked, this,
            [this] { batch(Active); });
    connect(resumeAll, &QAbstractButton::clicked, this,
            [this] { batch(Paused); });
    connect(clearAll, &QAbstractButton::clicked, this,
            [this] { batch(Finished); });
    composer = new Dialog(this, "New download");
    preferences = new Dialog(this, "Settings");
    overrides = new Dialog(composer, "This download");
    auto showSettings = [this] { preferences->present(430); };
    connect(settings, &QAbstractButton::clicked, this, showSettings);
    address->setPlaceholderText("Paste a URL or magnet link");
    address->setAccessibleName("Download address");
    address->setAcceptDrops(false);
    address->setFixedHeight(48);
    address->setMaxLength(16385);
    addressIcon = address->addAction(QIcon(), QLineEdit::LeadingPosition);
    addressIcon->setEnabled(false);
    pasteAction = address->addAction(QIcon(), QLineEdit::TrailingPosition);
    pasteAction->setText("Paste link");
    pasteAction->setToolTip("Paste link");
    connect(pasteAction, &QAction::triggered, this,
            [this] { prefill(QApplication::clipboard()->text().trimmed()); });
    composer->body->addWidget(address);
    auto summary = new QWidget;
    auto details = new QHBoxLayout(summary);
    details->setContentsMargins(0, 0, 0, 0);
    auto description = new QLabel;
    description->setProperty("muted", true);
    description->setFont(type(font(), 13));
    auto options = new Button("Download settings", Settings);
    connect(options, &QAbstractButton::clicked, this, [this] {
      overrides->present(430);
    });
    details->addWidget(options);
    details->addWidget(description, 1);
    auto single = new QLabel("1 (streaming)");
    auto unavailable = new QLabel("Not an archive");
    auto describe = [this, description, single, unavailable] {
      const QUrl url(address->text().trimmed());
      const auto suffix = url.path(QUrl::FullyEncoded).section('.', -1).toLower();
      static const QStringList archives = {"zip", "tar", "gz", "xz", "bz2", "zst",
                                            "tgz", "txz", "tbz2", "tzst"};
      jobUnpack->setEnabled(url.scheme() != "magnet" && archives.contains(suffix));
      jobUnpack->setVisible(jobUnpack->isEnabled());
      unavailable->setVisible(!jobUnpack->isEnabled());
      jobLanes->setVisible(!extracting());
      single->setVisible(extracting());
      auto n = extracting() ? 1 : jobLanes->currentData().toInt();
      auto detail =
          QString::number(n) + (n == 1 ? " connection" : " connections");
      detail += "  ·  " + jobLimit->text();
      if (extracting())
        detail += "  ·  Extract archives";
      description->setText(detail);
    };
    feedback->addWidget(summary);
    notice->setWordWrap(true);
    notice->setFixedHeight(fontMetrics().height() * 2);
    notice->setFont(type(font(), 13));
    feedback->addWidget(notice);
    composer->body->addLayout(feedback);
    auto row = new QHBoxLayout;
    composer->body->addLayout(row);
    auto file = new Button("Open torrent", Torrent, true);
    connect(file, &QAbstractButton::clicked, this, &Deck::openTorrent);
    row->addWidget(file);
    row->addStretch();
    row->addWidget(start);
    start->setEnabled(false);
    auto addOption = [this, single, unavailable](Dialog *window, QString title, QWidget *control) {
      auto line = new QHBoxLayout;
      auto label = new QLabel(title);
      label->setBuddy(control);
      control->setAccessibleName(title);
      control->setFixedHeight(36);
      if (!qobject_cast<QCheckBox *>(control))
        control->setFixedWidth(146);
      line->addWidget(label, 1);
      line->addWidget(control);
      if (control == jobLanes || control == jobUnpack) {
        auto hint = control == jobLanes ? single : unavailable;
        hint->setFixedHeight(36);
        hint->setProperty("muted", true);
        line->addWidget(hint);
      }
      window->body->addLayout(line);
    };
    auto transferFields = [&](Dialog *window, QComboBox *connections,
                              QSpinBox *speedLimit, QCheckBox *extract) {
      for (int n : {1, 2, 4, 8, 16})
        connections->addItem(QString::number(n), n);
      connections->setCurrentIndex(2);
      speedLimit->setButtonSymbols(QAbstractSpinBox::NoButtons);
      speedLimit->setRange(0, 9999999);
      speedLimit->setSuffix(" KiB/s");
      speedLimit->setSpecialValueText("Unlimited");
      speedLimit->setToolTip("Speed limit in KiB/s · 0 for unlimited");
      addOption(window, "Maximum connections", connections);
      addOption(window, "Speed limit", speedLimit);
      addOption(window, "Extract archives", extract);
    };
    appearance->addItem("System", int(ThemeMode::System));
    appearance->addItem("Light", int(ThemeMode::Light));
    appearance->addItem("Dark", int(ThemeMode::Dark));
    addOption(preferences, "Appearance", appearance);
    auto defaults = new QLabel("New downloads");
    defaults->setFont(type(font(), 16, QFont::DemiBold));
    preferences->body->addSpacing(4);
    preferences->body->addWidget(defaults);
    transferFields(preferences, lanes, limit, unpack);
    transferFields(overrides, jobLanes, jobLimit, jobUnpack);
    connect(address, &QLineEdit::textChanged, this, describe);
    connect(jobLanes, &QComboBox::currentIndexChanged, this, describe);
    connect(jobLimit, &QSpinBox::valueChanged, this, describe);
    connect(jobUnpack, &QCheckBox::toggled, this, describe);
    describe();
    connect(address, &QLineEdit::textChanged, this, [this](QString text) {
      feedback->setCurrentIndex(0);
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
      if (!valid && !text.trimmed().isEmpty()) {
        feedback->setCurrentWidget(notice);
        notice->setText("Enter a supported URL, magnet link or .torrent file.");
      }
    });
    connect(address, &QLineEdit::returnPressed, start, &QAbstractButton::click);
    tree->setHeader(new Header(tree));
    tree->setHeaderLabels({"File", "Status", "Size", "Speed", ""});
    tree->setItemDelegate(new Row(tree));
    useSlimBar(tree->verticalScrollBar());
    compact(*tree);
    tree->setFrameShape(QFrame::NoFrame);
    tree->setRootIsDecorated(false);
    tree->setUniformRowHeights(true);
    tree->setMouseTracking(true);
    tree->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    tree->header()->setStretchLastSection(false);
    tree->header()->setSectionResizeMode(QHeaderView::Fixed);
    tree->header()->setSectionResizeMode(File, QHeaderView::Stretch);
    tree->header()->setSectionsMovable(false);
    tree->setVerticalScrollMode(QAbstractItemView::ScrollPerPixel);
    tree->setSelectionMode(QAbstractItemView::ExtendedSelection);
    tree->setAccessibleName("Transfers");
    content->addWidget(tree, 1);
    auto blank = new QVBoxLayout(tree->viewport());
    blank->addWidget(empty, 0, Qt::AlignCenter);
    auto intro = new QVBoxLayout(welcome);
    intro->setSpacing(12);

    art->setPixmap(
        QPixmap(":/inbox.svg").scaledToWidth(288, Qt::SmoothTransformation));
    intro->addWidget(art, 0, Qt::AlignCenter);

    auto title = new QLabel("Drop a link or torrent here");
    title->setFont(type(font(), 26, QFont::Bold));
    intro->addWidget(title, 0, Qt::AlignCenter);
    auto newLink = new Button("New download", Add, true, true);
    auto open = new Button("Open torrent", Torrent, true);
    auto ctas = new QHBoxLayout;
    ctas->setSpacing(8);
    ctas->addStretch();
    ctas->addWidget(newLink);
    ctas->addWidget(open);
    ctas->addStretch();
    intro->addSpacing(5);
    intro->addLayout(ctas);
    content->addWidget(welcome, 0, Qt::AlignCenter);
    connect(newLink, &QAbstractButton::clicked, this, &Deck::newDownload);
    connect(open, &QAbstractButton::clicked, this, &Deck::openTorrent);
    actionsFor (*this)(nullptr, "Settings", QKeySequence("Ctrl+,"),
                       showSettings);
    actionsFor (*this)(nullptr, "New download", QKeySequence::New,
                       [this] { newDownload(); });
    actionsFor (*this)(nullptr, "Search", QKeySequence::Find, [this] {
      if (items.isEmpty())
        return;
      tree->clearSelection();
      layoutColumns();
      find->setFocus();
      find->selectAll();
    });
    actionsFor (*this)(nullptr, "Address", QKeySequence("Ctrl+L"),
                       [this] { newDownload(); });
    actionsFor (*this)(nullptr, "Cancel", QKeySequence("Escape"), [this] {
      if (!tree->selectedItems().isEmpty())
        tree->clearSelection();
      else
        find->clear();
    });
    tree->setContextMenuPolicy(Qt::CustomContextMenu);
    connect(
        tree, &QWidget::customContextMenuRequested, this, [this](QPoint pos) {
          auto item = static_cast<Transfer *>(tree->itemAt(pos));
          if (!item)
            return;
          ChromeMenu menu(this);
          auto addAction = [&] {
            menu.addAction(item->action->image(), item->action->text(),
                           item->action, &QAbstractButton::click);
          };
          if (item->status != Finished)
            addAction();
          menu.addAction(downloads->image(), "Show files", item->folder,
                         &QAbstractButton::click);
          menu.addAction(systemIcon(*this, "edit-copy", QStyle::SP_FileIcon),
                         "Copy link", [link = item->link] {
                           QApplication::clipboard()->setText(link);
                         });
          if (item->status == Finished)
            addAction();
          if (item->dismiss &&
              (item->status == Paused || item->status == Failed)) {
            menu.addAction(
                systemIcon(*this, "window-close", QStyle::SP_DialogCloseButton),
                "Remove from list (keep files)", item->dismiss);
          }
          menu.exec(tree->viewport()->mapToGlobal(pos));
        });
    styleFields();
    refresh();
  }
  void error(QString message) {
    feedback->setCurrentWidget(notice);
    notice->setText(message);

    newDownload();
    address->setFocus();
  }
  void resetFilter() {
    choose(0);
    tree->clearSelection();
    find->clear();
  }
  Transfer *add(QString name, QString source, QString link) {
    auto item = new Transfer(name, source, link);
    item->changed = [this] { requestRefresh(); };
    item->created = ++serial;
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
