#pragma once

#include <QAbstractItemView>
#include <QAction>
#include <QBoxLayout>
#include <QKeySequence>
#include <QHeaderView>
#include <utility>
#include <QMenu>
#include <QScrollArea>
#include <QToolButton>
#include <QToolBar>
#include <QLabel>
#include <QPushButton>
#include <QPointer>
#include <QProgressBar>
#include <functional>
#include <QStyle>
#include <QStyledItemDelegate>
#include <QFormLayout>

namespace smallthingz {
enum class Surface { Content, Side, Chrome };
QColor surface(const QPalette &, Surface);
int spacing(const QWidget &);
QIcon systemIcon(const QWidget &, const QString &, QStyle::StandardPixmap);

// Use during setup while host is alive. A menu owns its entries, otherwise
// host owns them. The host is also the callback context and shortcut target.
inline auto actionsFor(QWidget &host, Qt::ShortcutContext scope = Qt::WindowShortcut)
{
    return [&host, scope](QMenu *menu, const QString &text,
                          const QKeySequence &key, auto callback) -> QAction * {
        auto *action = menu ? menu->addAction(text) : new QAction(text, &host);
        action->setShortcutContext(scope);
        action->setShortcut(key);
        QObject::connect(action, &QAction::triggered, &host, std::move(callback));
        if (menu != &host)
            host.addAction(action);
        return action;
    };
}

class Panel : public QWidget {
public:
    explicit Panel(Surface role, QWidget *parent = nullptr,
                   QBoxLayout::Direction direction = QBoxLayout::TopToBottom);
    QBoxLayout *box() const { return layout_; }
protected:
    void paintEvent(QPaintEvent *) override;
    void changeEvent(QEvent *) override;
private:
    void adjustSpacing();
    Surface role_;
    QBoxLayout *layout_;
};

// A single continuous palette surface with native header labels.
class FlatHeader final : public QHeaderView {
public:
    explicit FlatHeader(QWidget *parent = nullptr) : QHeaderView(Qt::Horizontal, parent) {}
    QSize sizeHint() const override;
protected:
    void paintSection(QPainter *, const QRect &, int logicalIndex) const override;
};

// Native, noninteractive explanatory text. Markup in app/user text is literal.
QLabel *plainTextNote(const QString &text,QWidget *parent=nullptr);

// A native text action using the same themed glyph and Compact logical icon
// metrics as IconButton, while retaining QPushButton text/default semantics.
class TextActionButton final : public QPushButton {
public:
    TextActionButton(const QString &label,const QString &themeName,
                     QStyle::StandardPixmap fallback,QWidget *parent=nullptr);
protected:
    void changeEvent(QEvent *) override;
private:
    void refresh();
    QString name_;
    QStyle::StandardPixmap fallback_;
};

template<class Callback>
TextActionButton *textActionButton(QWidget &context,const QString &label,
    const QString &themeName,QStyle::StandardPixmap fallback,
    Callback &&callback,QWidget *parent=nullptr)
{
    auto *button=new TextActionButton(label,themeName,fallback,parent?parent:&context);
    QObject::connect(button,&QPushButton::clicked,&context,std::forward<Callback>(callback));
    return button;
}

// A native form with shared responsive row spacing. Does not change margins,
// field growth, alignment, button roles, or child minimum sizes.
class FormRows final : public QFormLayout {
public:
    explicit FormRows(QWidget &parent);
    // For nesting under an existing outer layout, pass nullptr as layoutParent.
    // Metrics still follow the supplied non-owning widget context.
    FormRows(QWidget &metricContext,QWidget *layoutParent);
protected:
    bool eventFilter(QObject *,QEvent *) override;
private:
    void refreshSpacing();
    QPointer<QWidget> metricContext_;
    const bool direct_;
    QMargins initialMargins_, lastMargins_;
    bool ownsDefaultMargins_=true;
};

// A native QToolBar with the same logical icon recipe as Toolbar IconButton.
// Qt retains ownership of action layout, overflow, movable areas and docking.
class ChromeToolBar final : public QToolBar {
public:
    explicit ChromeToolBar(const QString &title, QWidget *parent = nullptr);
protected:
    void changeEvent(QEvent *) override;
private:
    void refreshMetrics();
};

class IconButton : public QToolButton {
public:
    // Compact is the established inline/settings control. Toolbar selects
    // the MyFM chrome's shared logical icon and action hit geometry.
    enum class MetricRole { Compact, Toolbar };
    IconButton(const QString &label, const QString &themeName,
               QStyle::StandardPixmap fallback, QWidget *parent = nullptr);
    IconButton(const QString &label, const QString &themeName,
               QStyle::StandardPixmap fallback, MetricRole role, QWidget *parent = nullptr);
    void setSymbol(const QString &name, QStyle::StandardPixmap fallback);
    MetricRole metricRole() const { return role_; }
    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;
protected:
    void changeEvent(QEvent *) override;
private:
    void refresh();
    QSize withRoleExtent(QSize native) const;
    QString name_;
    QStyle::StandardPixmap fallback_;
    const MetricRole role_;
};

enum class StatusKind { Empty, Loading, Partial, Error };
enum class StatusPlacement { Centered, Inline };

// Meaningful caller-owned status copy/art/action. No generated prose or fake
// action: absent fields occupy no space. The latest callback wins even when
// all visible state stays the same.
struct StatusPresentation {
    StatusKind kind=StatusKind::Empty;
    QIcon glyph;
    QString title, detail, accessibleDescription, actionText;
    QIcon actionIcon;
    bool actionEnabled=true;
};

class StatusSurface final : public QWidget {
public:
    explicit StatusSurface(QWidget *parent=nullptr);
    explicit StatusSurface(StatusPlacement placement,QWidget *parent=nullptr);
    void bind(StatusPresentation state,std::function<void()> action={});
protected:
    bool event(QEvent *) override;
    void changeEvent(QEvent *) override;
    void resizeEvent(QResizeEvent *) override;
private:
    void refreshMetrics(bool refreshMark=false);
    void updateMark();
    StatusPresentation state_;
    std::function<void()> action_;
    QScrollArea *scroll_=nullptr;
    QWidget *card_=nullptr;
    QVBoxLayout *outer_=nullptr;
    QBoxLayout *stack_=nullptr;
    QWidget *textBlock_=nullptr;
    const StatusPlacement placement_;
    QLabel *mark_=nullptr,*title_=nullptr,*detail_=nullptr;
    QProgressBar *progress_=nullptr;
    QPushButton *primary_=nullptr;
    int markSize_=0;
    bool bound_=false;
};

// Static placeholder for only the unavailable section of an otherwise usable
// page. No animation clock, no synthetic rows, no event interception.
class PreviewPlaceholder final : public QWidget {
public:
    explicit PreviewPlaceholder(QString accessibleDescription,int lines=3,QWidget *parent=nullptr);
    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;
protected:
    void paintEvent(QPaintEvent *) override;
private:
    int lines_;
};

// Set DecorationRole for the leading symbol and Subtitle for the second line.
class SummaryDelegate final : public QStyledItemDelegate {
public:
    using QStyledItemDelegate::QStyledItemDelegate;
    enum { Subtitle = Qt::UserRole + 50 };
    QSize sizeHint(const QStyleOptionViewItem &, const QModelIndex &) const override;
    void paint(QPainter *, const QStyleOptionViewItem &, const QModelIndex &) const override;
};

void compactForm(QFormLayout &);
void compact(QAbstractItemView &);
void compact(QMenu &);
void scrollContent(QScrollArea &, QWidget *content);
}
