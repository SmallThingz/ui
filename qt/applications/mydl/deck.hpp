#pragma once
#include "visuals.hpp"
#include <QtWidgets>
#include <smallthingz/chrome.hpp>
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
  QLabel *title = new QLabel;
  QWidget *choices = new QWidget;
  QWidget *welcome = new QWidget, *sidebar = new QWidget, *tools = new QWidget,
          *composer = new QWidget;
  QVBoxLayout *content;
  Button *narrow = new Button("Filter downloads", Library),
         *bulk = new Button("Actions", More),
         *sort = new Button("Sort downloads", Sort);
  Button *create = new Button("New download", Add, true, true),
         *torrent = new Button("Open torrent", Torrent, true);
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
  QPropertyAnimation *reveal =
      new QPropertyAnimation(composer, "maximumHeight", this);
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
      button->setVisible(wide || (selected && button == preferred && button->isEnabled()));
    bulk->setVisible(!wide);
    for (auto b : {torrent, create}) {
      b->setToolButtonStyle(width() >= 1060 ? Qt::ToolButtonTextBesideIcon
                                            : Qt::ToolButtonIconOnly);
      b->setFixedSize(b->sizeHint());
    }
    find->setPlaceholderText(width() >= 1160 ? "Search downloads" : "Search");
    content->setContentsMargins(wide ? 26 : 12, wide ? 21 : 12, wide ? 20 : 12,
                                0);
    bool entering = composer->isEnabled();
    create->primary = !entering;
    create->update();
    choices->setVisible(!entering);
    title->setText(entering ? "New download" : "Drop a link or torrent here");
    art->setVisible(height() > 500 || !entering);
    if (content->indexOf(composer) != (populated ? 2 : 3)) {
      content->removeWidget(composer);
      content->insertWidget(populated ? 2 : 3, composer);
    }
    composer->setMaximumWidth(populated ? QWIDGETSIZE_MAX : 700);
    content->setStretch(1, populated ? 0 : 1);
    content->setStretch(5, populated ? 0 : 1);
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
    lanes->setStyleSheet("QComboBox {" + style +
                         "} QComboBox::drop-down {border:none;width:22px;} "
                         "QComboBox::down-arrow "
                         "{width:14px;height:14px;image:url(:/chevron.svg);}");
    limit->setStyleSheet("QSpinBox {" + style + "}");
    unpack->setStyleSheet(
        QString("QCheckBox {spacing:8px;color:%1;} QCheckBox::indicator "
                "{width:18px;height:18px;border-radius:5px;background:%2;} "
                "QCheckBox::indicator:checked "
                "{background:%3;image:url(:/tick.svg);}")
            .arg(c.ink.name(), mix(c.canvas, c.ink, .18).name(),
                 c.primary.name()));
    speed->setStyleSheet("color:" + c.accent.name());
    notice->setStyleSheet("color:" + c.red.name());
    for (auto l : findChildren<QLabel *>())
      if (l != speed && l != notice)
        l->setStyleSheet(
            "color:" + (l->property("muted").toBool() ? c.soft : c.ink).name());
  }
  void expand(bool on) {
    composer->setEnabled(on);
    layoutColumns();
    reveal->stop();
    reveal->setStartValue(composer->maximumHeight());
    reveal->setEndValue(on ? composer->sizeHint().height() : 0);
    reveal->start();

    if (on) {
      address->setFocus();
      address->selectAll();
    } else
      tree->setFocus();
  }
  void openTorrent() {
    auto path = QFileDialog::getOpenFileName(this, "Open torrent", {},
                                             "Torrents (*.torrent)");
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
  QComboBox *lanes = new QComboBox;
  QSpinBox *limit = new QSpinBox;
  QCheckBox *unpack = new QCheckBox("Extract archives");
  Button *start = new Button("Start", Arrow, true, true);
  Button *downloads = new Button("Open folder", Folder, true);
  void prefill(QString text) {
    if (text.trimmed().contains('\n')) {
      address->clear();
      error("Add one link or torrent at a time.");
      return;
    }
    address->setText(text);
    expand(true);
  }
  void submitted() {
    address->clear();
    expand(false);
  }
  Deck() {
    auto family = font();
    family.setFamilies({"Adwaita Sans", "Noto Sans", font().family()});
    setFont(type(family, 14));
    setWindowTitle("mydl");
    resize(1160, 670);
    setMinimumSize(510, 456);
    setAcceptDrops(true);
    auto root = new QHBoxLayout(this);
    root->setContentsMargins(0, 0, 0, 0);
    root->setSpacing(0);
    auto nav = new QVBoxLayout(sidebar);
    nav->setContentsMargins(14, 21, 14, 20);
    nav->setSpacing(4);
    sidebar->setFixedWidth(222);
    auto brand = new QHBoxLayout;
    brand->setContentsMargins(10, 0, 0, 25);
    brand->setSpacing(10);
    auto mark = new QLabel;
    mark->setPixmap(windowIcon().pixmap(36));
    auto name = new QLabel("mydl");
    name->setFont(type(font(), 25, QFont::Bold));
    brand->addWidget(mark);
    brand->addWidget(name, 1);
    nav->addLayout(brand);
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
    nav->addWidget(downloads, 0, Qt::AlignLeft);
    root->addWidget(sidebar);
    content = new QVBoxLayout;
    content->setSpacing(0);
    root->addLayout(content, 1);
    auto bar = new QHBoxLayout(tools);
    bar->setContentsMargins(0, 0, 0, 14);
    bar->setSpacing(5);
    bar->addWidget(narrow);
    find->setPlaceholderText("Search downloads");
    find->setAccessibleName("Search downloads");
    find->setClearButtonEnabled(true);
    find->setFixedHeight(39);
    find->setMinimumWidth(80);
    find->setMaximumWidth(280);
    find->addAction(QIcon(symbol(Search, Colors(palette()).soft)),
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
    menu->addAction(downloads->image(), "Open folder", downloads,
                    &QAbstractButton::click);
    bar->addWidget(bulk);
    bar->addSpacing(6);
    bar->addWidget(torrent);
    bar->addWidget(create);
    content->addWidget(tools);
    content->addStretch(1);
    connect(create, &QAbstractButton::clicked, this, [this] { expand(true); });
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
    content->addWidget(composer);
    auto clip = new QVBoxLayout(composer);
    clip->setContentsMargins(0, 0, 0, 0);
    auto fields = new QWidget;
    clip->addWidget(fields, 0, Qt::AlignTop);
    auto form = new QVBoxLayout(fields);
    form->setSizeConstraint(QLayout::SetMinimumSize);
    form->setContentsMargins(0, 0, 0, 14);
    auto input = new QHBoxLayout;
    form->addLayout(input);
    address->setPlaceholderText("Paste a URL or magnet link");
    address->setAccessibleName("Download address");
    address->setAcceptDrops(false);
    address->setClearButtonEnabled(true);
    address->setFixedHeight(40);
    auto close = new Button("Close", Close);
    input->addWidget(address, 1);
    input->addWidget(start);
    input->addWidget(close);
    connect(close, &QAbstractButton::clicked, this, [this] { expand(false); });
    start->setEnabled(false);
    auto row = new QHBoxLayout;
    form->addLayout(row);
    for (int n : {1, 2, 4, 8, 16})
      lanes->addItem(
          QString::number(n) + (n == 1 ? " connection" : " connections"), n);
    lanes->setCurrentIndex(2);
    lanes->setAccessibleName("Maximum connections");
    limit->setButtonSymbols(QAbstractSpinBox::NoButtons);
    limit->setMinimumWidth(108);
    limit->setRange(0, 9999999);
    limit->setSuffix(" KiB/s");
    limit->setSpecialValueText("Unlimited");
    limit->setAccessibleName("Speed limit");
    limit->setToolTip("Speed limit in KiB/s · 0 for unlimited");
    row->addStretch();
    row->addWidget(lanes);
    auto speedTitle = new QLabel("Speed limit");
    speedTitle->setProperty("muted", true);
    row->addSpacing(6);
    row->addWidget(speedTitle);
    row->addWidget(limit);
    row->addSpacing(6);
    row->addWidget(unpack);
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
      if (!valid && !text.trimmed().isEmpty()) {
        notice->setText("Enter a supported URL, magnet link or .torrent file.");
        notice->show();
      }
      if (composer->isEnabled()) {
        if (reveal->state() == QAbstractAnimation::Running)
          reveal->setEndValue(composer->sizeHint().height());
        else
          composer->setMaximumHeight(composer->sizeHint().height());
      }
    });
    connect(address, &QLineEdit::returnPressed, start, &QAbstractButton::click);
    notice->hide();
    notice->setWordWrap(true);
    form->addWidget(notice);
    composer->setEnabled(false);
    composer->setMaximumHeight(0);
    reveal->setDuration(170);
    reveal->setEasingCurve(QEasingCurve::OutCubic);
    connect(reveal, &QPropertyAnimation::finished, this,
            [this] { layoutColumns(); });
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

    title->setFont(type(font(), 26, QFont::Bold));
    intro->addWidget(title, 0, Qt::AlignCenter);
    auto paste = new Button("Paste link", Clipboard, true, true);
    auto file = new Button("Open torrent", Torrent, true);
    auto ctas = new QHBoxLayout(choices);
    ctas->setContentsMargins(0, 0, 0, 0);
    ctas->setSpacing(8);
    ctas->addStretch();
    ctas->addWidget(paste);
    ctas->addWidget(file);
    ctas->addStretch();
    intro->addSpacing(5);
    intro->addWidget(choices);
    content->insertWidget(3, welcome);
    content->addStretch(1);
    connect(paste, &QAbstractButton::clicked, this,
            [this] { prefill(QApplication::clipboard()->text().trimmed()); });
    connect(file, &QAbstractButton::clicked, this, &Deck::openTorrent);
    actionsFor (*this)(nullptr, "Search", QKeySequence::Find, [this] {
      if (items.isEmpty())
        return;
      tree->clearSelection();
      layoutColumns();
      find->setFocus();
      find->selectAll();
    });
    actionsFor (*this)(nullptr, "Address", QKeySequence("Ctrl+L"),
                       [this] { expand(true); });
    actionsFor (*this)(nullptr, "Cancel", QKeySequence("Escape"), [this] {
      if (composer->maximumHeight())
        expand(false);
      else if (!tree->selectedItems().isEmpty())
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
    notice->setText(message);
    notice->show();
    expand(true);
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
