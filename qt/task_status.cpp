#include <smallthingz/task_status.hpp>
#include <QApplication>
#include <QClipboard>
#include <QEvent>
#include <QLabel>
#include <QGridLayout>
#include <QTextDocument>
#include <QProgressBar>

namespace smallthingz {
TaskStatus::TaskStatus(QWidget *parent)
    : QWidget(parent), label_(new QLabel(this)),
      copy_(new IconButton({}, QStringLiteral("edit-copy"), QStyle::SP_FileIcon, this)),
      progress_(new QProgressBar(this))
{
    auto *box = new QGridLayout(this);
    box->setContentsMargins(0, 0, 0, 0);
    box->setSpacing(spacing(*this));
    box->addWidget(label_, 0, 0);
    box->addWidget(copy_, 0, 1);
    box->addWidget(progress_, 1, 0, 1, 2);
    box->setColumnStretch(0, 1);
    label_->setTextFormat(Qt::PlainText);
    label_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Preferred);
    label_->installEventFilter(this);
    progress_->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Fixed);
    clearProgress();
    translateControls();
    copy_->setFocusPolicy(Qt::StrongFocus);
    copy_->setEnabled(false);
    connect(copy_, &QToolButton::clicked, this, [this] {
        QApplication::clipboard()->setText(message_);
    });
}

void TaskStatus::translateControls()
{
    const auto copy = QCoreApplication::translate("TaskStatus", "Copy status");
    copy_->setText(copy);
    copy_->setAccessibleName(copy);
    copy_->setToolTip(copy);
    progress_->setAccessibleName(QCoreApplication::translate("TaskStatus", "Task progress"));
}

void TaskStatus::setMessage(const QString &message)
{
    message_ = message;
    copy_->setEnabled(!message.isEmpty());
    label_->setAccessibleName(message);
    refreshMessage();
}

void TaskStatus::refreshMessage()
{
    const auto line = message_.simplified();
    label_->setText(label_->fontMetrics().elidedText(line, Qt::ElideRight,
                                                     label_->contentsRect().width()));
    label_->setToolTip(label_->text() == message_ ? QString() : Qt::convertFromPlainText(message_));
}

bool TaskStatus::eventFilter(QObject *object, QEvent *event)
{
    if (object == label_ && (event->type() == QEvent::Resize || event->type() == QEvent::FontChange))
        refreshMessage();
    return QWidget::eventFilter(object, event);
}

void TaskStatus::changeEvent(QEvent *event)
{
    QWidget::changeEvent(event);
    if (event->type() == QEvent::LanguageChange)
        translateControls();
    if (event->type() == QEvent::FontChange)
        layout()->setSpacing(spacing(*this));
}

void TaskStatus::setProgress(int completed, int total)
{
    progress_->setRange(0, qMax(0, total));
    progress_->setValue(qBound(0, completed, progress_->maximum()));
    progress_->show();
}

void TaskStatus::clearProgress()
{
    progress_->hide();
}
}
