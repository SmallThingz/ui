#pragma once

#include <smallthingz/widgets.hpp>

class QLabel;
class QProgressBar;

namespace smallthingz {
// A compact, single-line message with optional progress. Only explicit
// activation of the copy button writes the complete message to the clipboard.
class TaskStatus : public QWidget {
public:
    explicit TaskStatus(QWidget *parent = nullptr);
    void setMessage(const QString &message);
    const QString &message() const { return message_; }
    IconButton *copyButton() const { return copy_; }

    // A nonpositive total indicates an unknown amount of work.
    void setProgress(int completed, int total);
    void clearProgress();
protected:
    void changeEvent(QEvent *) override;
    bool eventFilter(QObject *, QEvent *) override;
private:
    void refreshMessage();
    void translateControls();
    QString message_;
    QLabel *label_;
    IconButton *copy_;
    QProgressBar *progress_;
};
}
