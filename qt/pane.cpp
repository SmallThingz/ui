#include <smallthingz/pane.hpp>
#include <QLabel>
#include <QApplication>
#include <QPainter>

namespace smallthingz {
namespace {
class Heading : public QLabel {
public:
    explicit Heading(QWidget *parent) : QLabel(parent)
    {
        setTextFormat(Qt::PlainText);
        setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Fixed);
        QFont emphasis;
        emphasis.setBold(true);
        setFont(emphasis);
    }

protected:
    void paintEvent(QPaintEvent *) override
    {
        QPainter painter(this);
        const auto visible = fontMetrics().elidedText(text(), Qt::ElideRight, width());
        style()->drawItemText(&painter, contentsRect(),
                              Qt::AlignLeading | Qt::AlignVCenter | Qt::TextSingleLine,
                              palette(), isEnabled(), visible, foregroundRole());
    }
};
}

Pane::Pane(const QString &title, QWidget *content, QWidget *parent, Surface role)
    : Panel(role, parent), header_(new QHBoxLayout), heading_(new Heading(this))
{
    setTitle(title);
    header_->addWidget(heading_, 1);
    box()->addLayout(header_);
    if (qobject_cast<QAbstractScrollArea *>(content)) {
        box()->addWidget(content, 1);
    } else {
        auto *area = new QScrollArea(this);
        if (!content)
            content = new QWidget;
        const bool fill = content->autoFillBackground();
        scrollContent(*area, content);
        // Mnemonics and programmatic focus can skip normal Tab traversal.
        connect(qApp, &QApplication::focusChanged, area, [area](QWidget *, QWidget *next) {
            if (next && area->widget() && area->widget()->isAncestorOf(next))
                area->ensureWidgetVisible(next, 0, 0);
        });
        // Let the Panel surface show through unpainted parts of the body.
        area->viewport()->setAutoFillBackground(false);
        content->setAutoFillBackground(fill);
        box()->addWidget(area, 1);
    }
}

void Pane::setTitle(const QString &title)
{
    setAccessibleName(title);
    heading_->setText(title);
    heading_->setAccessibleName(title);
    heading_->setToolTip(title.isEmpty() ? QString()
        : QStringLiteral("<qt>%1</qt>").arg(title.toHtmlEscaped()));
}

QString Pane::title() const
{
    return heading_->text();
}
}
