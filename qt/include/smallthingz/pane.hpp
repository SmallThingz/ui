#pragma once

#include <smallthingz/widgets.hpp>

class QLabel;

namespace smallthingz {
// A fixed heading above a scrolling body. Takes ownership of content.
// Item views and other QAbstractScrollAreas retain their own scrollbars.
class Pane : public Panel {
public:
    Pane(const QString &title, QWidget *content, QWidget *parent = nullptr,
         Surface role = Surface::Side);
    void setTitle(const QString &title);
    QString title() const;
    // Append optional controls after the flexible title.
    QBoxLayout *header() const { return header_; }

private:
    QBoxLayout *header_;
    QLabel *heading_;
};
}
