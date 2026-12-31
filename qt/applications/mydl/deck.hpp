#pragma once
#include <QtWidgets>
#include <functional>
#include <smallthingz/surface_palette.hpp>
namespace mydl {
class Transfer final : public QWidget {
public:
  QLabel *title, *detail;
  QPushButton *action, *folder;
  QProgressBar *bar;
  explicit Transfer(QString text) {
    auto row = new QHBoxLayout(this);
    row->setContentsMargins(0, 12, 0, 12);
    auto col = new QVBoxLayout;
    title = new QLabel;
    text.replace('\n', ' ');
    title->setTextFormat(Qt::PlainText);
    title->setText(text);
    title->setToolTip(text);
    title->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    detail = new QLabel;
    detail->setTextFormat(Qt::PlainText);
    detail->setObjectName("meta");
    detail->setWordWrap(true);
    bar = new QProgressBar;
    bar->setFixedHeight(5);
    bar->setTextVisible(false);
    bar->hide();
    col->addWidget(title);
    col->addWidget(detail);
    col->addWidget(bar);
    row->addLayout(col, 1);
    folder = new QPushButton("Show files");
    action = new QPushButton;
    row->addWidget(folder);
    row->addWidget(action);
  }
  void updateState(QString value, QString button) {
    detail->setText(value);
    action->setText(button);
    auto m = QRegularExpression("(\\d+)%").match(value);
    bar->setVisible(m.hasMatch());
    if (m.hasMatch())
      bar->setValue(m.captured(1).toInt());
  }
};
class Deck final : public QWidget {
  QVBoxLayout *list;
  QLabel *empty;

public:
  QLineEdit *address;
  QComboBox *lanes;
  QSpinBox *limit;
  QCheckBox *unpack;
  QPushButton *start, *downloads;
  Deck() {
    setWindowTitle("mydl");
    resize(740, 520);
    setMinimumSize(490, 360);
    setFont(QFont("Inter", 11));
    auto base = smallthingz::ChromePalette::mix(
        QColor("#10151e"), palette().window().color(), 0.03);
    setStyleSheet(QString(R"(
     QWidget{color:#ebf3fa;background:%1}
     QLabel#brand{font-size:31px;font-weight:700;letter-spacing:-1px}
     QLabel#meta{color:#adbed2;font-size:13px}
     QPushButton,QLineEdit,QSpinBox,QComboBox{background:#243040;border:none;border-radius:10px;padding:11px 14px;selection-background-color:#367766}
     QPushButton{color:#abf4ce;font-weight:600}
     QPushButton:hover,QComboBox:hover{background:#34485a}
     QPushButton:pressed{background:#426477}
     QPushButton#primary{background:#abf4ce;color:#13202e}
     QPushButton#primary:hover{background:#ceffe6}
     QPushButton#primary:disabled{background:#506979}
     QCheckBox{spacing:9px}
     QCheckBox::indicator{width:17px;height:17px;border:1px solid #9cabbc;border-radius:5px}
     QCheckBox::indicator:checked{background:#abf4ce;border:1px solid #abf4ce}
     QScrollArea{border:none}
     QScrollBar:vertical{width:6px;background:transparent}
     QScrollBar::handle:vertical{background:#52667a;border-radius:3px;min-height:30px}
     QScrollBar::add-line:vertical,QScrollBar::sub-line:vertical{height:0}
     QProgressBar{background:#273344;border:0}
     QProgressBar::chunk{background:#abf4ce}
   )")
                      .arg(base.name()));
    auto col = new QVBoxLayout(this);
    col->setContentsMargins(24, 18, 24, 18);
    col->setSpacing(14);
    auto header = new QHBoxLayout;
    auto brand = new QLabel("mydl");
    brand->setObjectName("brand");
    header->addWidget(brand);
    header->addStretch();
    downloads = new QPushButton("Downloads");
    header->addWidget(downloads);
    col->addLayout(header);
    auto form = new QHBoxLayout;
    address = new QLineEdit;
    address->setPlaceholderText("Paste a link or magnet");
    address->setClearButtonEnabled(true);
    start = new QPushButton("Start download  ↓");
    start->setObjectName("primary");
    start->setEnabled(false);
    connect(address, &QLineEdit::textChanged, this, [this](QString s) {
      start->setEnabled(
          QRegularExpression(
              "^(https?://|davs?://|file://|ftp://|magnet:[?])\\S+$")
              .match(s.trimmed())
              .hasMatch());
    });
    auto paste = new QShortcut(QKeySequence("Ctrl+L"), this);
    connect(paste, &QShortcut::activated, this, [this] {
      address->setFocus();
      address->selectAll();
    });
    connect(address, &QLineEdit::returnPressed, start, &QPushButton::click);
    form->addWidget(address, 1);
    form->addWidget(start);
    col->addLayout(form);
    auto options = new QHBoxLayout;
    lanes = new QComboBox;
    for (int n : {1, 2, 4, 8, 16})
      lanes->addItem(QString::number(n) + (n == 1 ? " lane" : " lanes"), n);
    lanes->setCurrentIndex(2);
    limit = new QSpinBox;
    limit->setRange(0, 9999999);
    limit->setSuffix(" KiB/s");
    limit->setSpecialValueText("Unlimited");
    limit->setButtonSymbols(QAbstractSpinBox::NoButtons);
    unpack = new QCheckBox("Extract archives");
    options->addWidget(lanes);
    options->addWidget(limit);
    options->addStretch();
    options->addWidget(unpack);
    col->addLayout(options);
    col->addSpacing(6);
    auto heading = new QLabel("Transfers");
    heading->setStyleSheet("font-size:20px;font-weight:600");
    col->addWidget(heading);
    auto scroll = new QScrollArea;
    auto rows = new QWidget;
    list = new QVBoxLayout(rows);
    list->setContentsMargins(0, 0, 10, 0);
    list->setAlignment(Qt::AlignTop);
    empty = new QLabel("Your queue is clear");
    empty->setObjectName("meta");
    list->addWidget(empty);
    scroll->setWidgetResizable(true);
    scroll->setWidget(rows);
    scroll->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
    scroll->setVerticalScrollBarPolicy(Qt::ScrollBarAsNeeded);
    col->addWidget(scroll, 1);
  }
  Transfer *add(QString name) {
    empty->hide();
    auto item = new Transfer(name);
    list->insertWidget(0, item);
    return item;
  }
  void remove(Transfer *item) {
    list->removeWidget(item);
    item->deleteLater();
    empty->setVisible(list->count() == 1);
  }
};
} // namespace mydl
