#pragma once
#include <QtWidgets>
#include <QSaveFile>

// Only instantiated by the guarded private native drag test. Observe actual
// Qt event delivery and button selection, never change focus or invoke a
// click. The product chooser does not consume this receipt.
class PrivateDropChoiceObservation final:public QObject {
    QString path,clicked;
    QByteArray previous;
    QPointer<QMessageBox> dialog;
    QJsonArray keys;
    void publish(){
        if(!dialog)return;
        QJsonArray enabled,defaults;
        for(auto*b:dialog->buttons()){
            if(b->isEnabled())enabled.append(b->objectName());
            if(auto*p=qobject_cast<QPushButton*>(b);p&&p->isDefault())defaults.append(p->objectName());
        }
        auto*focus=QApplication::focusWidget();
        const auto data=QJsonDocument(QJsonObject{{"active",dialog->isActiveWindow()&&dialog->isVisible()},
            {"focused",focus&&dialog->isAncestorOf(focus)?focus->objectName():QString()},
            {"default",dialog->defaultButton()?dialog->defaultButton()->objectName():QString()},
            {"actualDefaults",defaults},{"enabled",enabled},{"keys",keys},{"clicked",clicked}}).toJson(QJsonDocument::Compact);
        if(data==previous)return;
        QSaveFile out(path);
        if(!out.open(QIODevice::WriteOnly)||out.write(data)!=data.size()||!out.commit()){qApp->exit(93);return;}
        previous=data;
    }
protected:
    bool eventFilter(QObject*receiver,QEvent*event)override{
        auto*w=qobject_cast<QWidget*>(receiver);
        if(dialog&&w&&w==QApplication::focusWidget()&&dialog->isAncestorOf(w)&&
           (event->type()==QEvent::KeyPress||event->type()==QEvent::KeyRelease)){
            auto*k=static_cast<QKeyEvent*>(event);
            const auto key=k->key();
            if(key==Qt::Key_Tab||key==Qt::Key_Backtab||key==Qt::Key_Space||key==Qt::Key_Return||key==Qt::Key_Enter||key==Qt::Key_Escape){
                if(keys.size()>=64){qApp->exit(93);return false;}
                keys.append(QJsonObject{{"key",key},{"press",event->type()==QEvent::KeyPress},
                    {"spontaneous",event->spontaneous()},{"repeat",k->isAutoRepeat()},{"receiver",w->objectName()}});
                // The key itself must first return to the real target. A
                // focusChanged receipt or the post-event publish then
                // exposes the actual new focus, not a guessed button.
                QTimer::singleShot(0,this,[this]{publish();});
            }
        }
        return false;
    }
public:
    PrivateDropChoiceObservation(QString file,QObject*parent):QObject(parent),path(std::move(file)){
        qApp->installEventFilter(this);
        connect(qApp,&QApplication::focusChanged,this,[this](QWidget*,QWidget*){publish();});
    }
    void observe(QMessageBox*box){
        if(!dialog){
            dialog=box;keys={};clicked.clear();previous.clear();
            connect(box,&QMessageBox::buttonClicked,this,[this](QAbstractButton*b){
                clicked=b?b->objectName():QString();publish();
            });
        }
        if(dialog==box)publish();
    }
};
