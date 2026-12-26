#include <smallthingz/properties.hpp>
#include <QFormLayout>
#include <QLabel>
#include <QLineEdit>

namespace smallthingz {
PropertiesForm::PropertiesForm(QWidget *parent)
    : QWidget(parent), form_(new QFormLayout(this))
{
    form_->setContentsMargins(0, 0, 0, 0);
    form_->setRowWrapPolicy(QFormLayout::WrapLongRows);
    form_->setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
    form_->setFormAlignment(Qt::AlignLeading | Qt::AlignTop);
    form_->setLabelAlignment(Qt::AlignLeading | Qt::AlignVCenter);
}

QLabel *PropertiesForm::addField(const QString &label, QWidget *editor)
{
    if (!editor)
        return nullptr;
    auto *caption = new QLabel(this);
    caption->setTextFormat(Qt::PlainText);
    caption->setText(label);
    caption->setWordWrap(true);
    caption->setBuddy(editor);
    form_->addRow(caption, editor);
    return caption;
}

QLineEdit *PropertiesForm::addValue(const QString &label, const QString &value)
{
    auto *editor = new QLineEdit(this);
    editor->setReadOnly(true);
    if (value.size() > editor->maxLength())
        editor->setMaxLength(value.size());
    editor->setText(value);
    editor->setCursorPosition(0);
    addField(label, editor);
    return editor;
}
}
