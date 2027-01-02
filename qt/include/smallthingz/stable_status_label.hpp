// SPDX-License-Identifier: MIT
#pragma once
#include <QEvent>
#include <QFontMetrics>
#include <QLabel>
#include <QTextDocument>
#include <QTextLayout>
#include <QStringList>

namespace smallthingz {
// Native plain-text retained status: size hint depends on the owner's
// configured line count and current font, never on asynchronous text.
// The complete original message remains accessible and available to the
// caller's existing copy/retry/details action; only overflow is elided.
class StableStatusLabel final : public QLabel {
public:
    explicit StableStatusLabel(int lines=1,QWidget *parent=nullptr)
        :QLabel(parent),lines_(qMax(1,lines)){
        setTextFormat(Qt::PlainText);
        setWordWrap(false);
        setSizePolicy(QSizePolicy::Ignored,QSizePolicy::Fixed);
    }
    void setStatusMessage(const QString &message){
        if(message_==message)return;
        message_=message;setAccessibleName(message_);refresh();
    }
    const QString &statusMessage()const{return message_;}
    QSize sizeHint()const override{
        const auto margins=contentsMargins();const auto fm=fontMetrics();
        return QSize(0,fm.height()+(lines_-1)*fm.lineSpacing()+
                       margins.top()+margins.bottom()+2*margin());
    }
    QSize minimumSizeHint()const override{return sizeHint();}
protected:
    void resizeEvent(QResizeEvent *e)override{QLabel::resizeEvent(e);refresh();}
    void changeEvent(QEvent *e)override{
        QLabel::changeEvent(e);
        if(e->type()==QEvent::FontChange||e->type()==QEvent::StyleChange||e->type()==QEvent::LayoutDirectionChange){
            updateGeometry();refresh();
        }
    }
private:
    void refresh(){
        const auto plain=message_.simplified();
        const auto fm=fontMetrics();
        const int width=qMax(0,contentsRect().width()-2*margin());
        QString display;
        if(lines_==1){
            // Exact original TaskStatus single-line elision recipe.
            display=fm.elidedText(plain,Qt::ElideRight,width);
        }else if(width>0&&!plain.isEmpty()){
            QTextLayout layout(plain,font());
            QTextOption option;option.setWrapMode(QTextOption::WrapAtWordBoundaryOrAnywhere);
            option.setTextDirection(layoutDirection());layout.setTextOption(option);
            QStringList visible;
            layout.beginLayout();
            for(int i=0;i<lines_;++i){
                auto line=layout.createLine();if(!line.isValid())break;
                line.setLineWidth(width);
                if(i==lines_-1)
                    visible.append(fm.elidedText(plain.mid(line.textStart()),Qt::ElideRight,width));
                else visible.append(plain.mid(line.textStart(),line.textLength()).trimmed());
            }
            layout.endLayout();
            display=visible.join(QChar('\n'));
        }
        if(text()!=display)setText(display);
        const auto tip=display==message_?QString():Qt::convertFromPlainText(message_);
        if(toolTip()!=tip)setToolTip(tip);
    }
    int lines_;
    QString message_;
};
}
