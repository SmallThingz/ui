#pragma once

#include <QWidget>

class QFormLayout;
class QLabel;
class QLineEdit;

namespace smallthingz {
// Place inside a Panel or scrollContent for long forms. Qt wraps individual
// rows according to the current font, style and editor size constraints.
class PropertiesForm : public QWidget {
public:
    explicit PropertiesForm(QWidget *parent = nullptr);

    // Takes ownership of editor. Labels support Qt '&' keyboard mnemonics.
    QLabel *addField(const QString &label, QWidget *editor);
    // Single-line plain text, keyboard selectable even for very long paths.
    QLineEdit *addValue(const QString &label, const QString &value);

private:
    QFormLayout *form_;
};
}
