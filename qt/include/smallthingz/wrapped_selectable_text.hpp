// SPDX-License-Identifier: MIT
#pragma once
#include <QEvent>
#include <QFontMetrics>
#include <QTextDocument>
#include <QTextEdit>
#include <QtMath>

namespace smallthingz {

// Read-only plain text that wraps within a native form even for a long
// unbroken token. Unlike selectable QLabel text, it does not make that token
// the form's minimum width. The original text remains selectable and copyable.
class WrappedSelectableText final : public QTextEdit {
public:
    explicit WrappedSelectableText(QWidget *parent = nullptr) : QTextEdit(parent) {
        setReadOnly(true);
        setTextInteractionFlags(Qt::TextSelectableByMouse | Qt::TextSelectableByKeyboard);
        setTabChangesFocus(true);
        setFrameShape(QFrame::NoFrame);
        setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
        setVerticalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
        setLineWrapMode(QTextEdit::WidgetWidth);
        setWordWrapMode(QTextOption::WrapAtWordBoundaryOrAnywhere);
        document()->setDocumentMargin(0);
        viewport()->setBackgroundRole(QPalette::Window);
        viewport()->setAutoFillBackground(false);
        QSizePolicy policy(QSizePolicy::Expanding, QSizePolicy::Preferred);
        policy.setHeightForWidth(true);
        setSizePolicy(policy);
        connect(this, &QTextEdit::textChanged, this, &QWidget::updateGeometry);
    }

    QSize minimumSizeHint() const override {
        const auto metrics = fontMetrics();
        return {qMax(1, metrics.horizontalAdvance(QLatin1Char('M'))), metrics.lineSpacing()};
    }
    QSize sizeHint() const override {
        const auto metrics = fontMetrics();
        const int width = qMax(minimumSizeHint().width(),
                               qMin(metrics.horizontalAdvance(toPlainText()),
                                    42 * qMax(1, metrics.averageCharWidth())));
        return {width, heightForWidth(width)};
    }
    int heightForWidth(int width) const override {
        QTextDocument measure;
        measure.setDefaultFont(document()->defaultFont());
        measure.setDefaultTextOption(document()->defaultTextOption());
        measure.setDocumentMargin(0);
        measure.setPlainText(toPlainText());
        measure.setTextWidth(qMax(1, width));
        return qMax(minimumSizeHint().height(), qCeil(measure.size().height()));
    }

protected:
    void changeEvent(QEvent *event) override {
        QTextEdit::changeEvent(event);
        if (event->type() == QEvent::FontChange || event->type() == QEvent::ApplicationFontChange ||
            event->type() == QEvent::StyleChange)
            updateGeometry();
    }
};

} // namespace smallthingz
