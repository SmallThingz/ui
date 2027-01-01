#pragma once
#include "visuals.hpp"

namespace mydl {
class Switch final : public QCheckBox {
  QVariantAnimation slide;
  qreal position = 0;

public:
  Switch() {
    setFixedWidth(42);
    setCursor(Qt::PointingHandCursor);
    slide.setDuration(135);
    slide.setEasingCurve(QEasingCurve::OutCubic);
    connect(&slide, &QVariantAnimation::valueChanged, this,
            [this](const QVariant &v) {
              position = v.toReal();
              update();
            });
    connect(this, &QCheckBox::toggled, this, [this](bool on) {
      slide.stop();
      slide.setStartValue(position);
      slide.setEndValue(on ? 1. : 0.);
      slide.start();
    });
  }

protected:
  bool hitButton(const QPoint &point) const override {
    return rect().contains(point);
  }
  void paintEvent(QPaintEvent *) override {
    Colors c(palette());
    QPainter p(this);
    p.setRenderHint(QPainter::Antialiasing);
    p.setPen(hasFocus() && testAttribute(Qt::WA_KeyboardFocusChange)
                 ? QPen(c.accent, 2)
                 : QPen(Qt::NoPen));
    p.setBrush(mix(mix(c.canvas, c.ink, underMouse() ? .42 : .32), c.primary,
                   position));
    p.drawRoundedRect(QRectF(1, height() / 2. - 11, 40, 22), 11, 11);
    p.setPen(Qt::NoPen);
    p.setBrush(c.canvas);
    p.drawEllipse(QPointF(12 + position * 18, height() / 2.), 8, 8);
  }
};

class Dialog final : public QDialog {
  QPropertyAnimation fade{this, "windowOpacity"};

protected:
  void paintEvent(QPaintEvent *) override {
    Colors c(palette());
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setBrush(c.canvas);
    painter.setPen(mix(c.canvas, c.ink, .2));
    painter.drawRoundedRect(rect().adjusted(1, 1, -1, -1), 18, 18);
  }

public:
  QVBoxLayout *body = new QVBoxLayout(this);
  Dialog(QWidget *parent, QString title)
      : QDialog(parent, Qt::Dialog | Qt::FramelessWindowHint) {
    setAttribute(Qt::WA_TranslucentBackground);
    setFont(parent->font());
    setWindowTitle(title);
    setAccessibleName(title);
    body->setContentsMargins(24, 18, 24, 24);
    body->setSpacing(14);
    auto heading = new QHBoxLayout;
    auto name = new QLabel(title);
    name->setFont(type(parent->font(), 22, QFont::Bold));
    auto close = new Button("Close", Close);
    heading->addWidget(name, 1);
    heading->addWidget(close);
    body->addLayout(heading);
    connect(close, &QAbstractButton::clicked, this, &QDialog::reject);
    fade.setDuration(150);
    fade.setEasingCurve(QEasingCurve::OutCubic);
    fade.setStartValue(0.);
    fade.setEndValue(1.);
  }
  void present(int preferredWidth) {
    if (isVisible())
      return;
    setFixedWidth(qMin(parentWidget()->width() - 48, preferredWidth));
    setFixedHeight(layout()->sizeHint().height());
    move(parentWidget()->mapToGlobal(parentWidget()->rect().center()) -
         rect().center());
    if (QApplication::platformName() == "xcb" ||
        QApplication::platformName() == "windows")
      fade.start();
    open();
  }
};
} // namespace mydl
