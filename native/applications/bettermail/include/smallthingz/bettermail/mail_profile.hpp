#pragma once
#include "desktop_widgets.hpp"

class MailProfile final : public QWidget {
    static constexpr int side = 144, jpegLimit = 23500, fileLimit = 16 * 1024 * 1024;
    static constexpr int maxValue = 5 + 4*((jpegLimit+2)/3);
    QSettings &prefs;
    QByteArray current, picking;
    QString user;
    QLabel *preview = new QLabel;
    QLabel *status = new QLabel;
    QLineEdit *initials = new QLineEdit;
    QPushButton *choose = new QPushButton(tr("Choose picture"));
    QPushButton *reset = new QPushButton(tr("Use default"));
    QThreadPool pool;
    QHash<QByteArray, QIcon> pictures;
    QHash<QByteArray, quint64> pending;
    quint64 serial = 0;

    static bool monogram(const QString &s) {
        static const QRegularExpression valid(R"(^[^\p{Z}\p{Cc}]{1,2}\z)");
        return s.isValidUtf16() && valid.match(s).hasMatch();
    }
    static QIcon picture(const QImage &image) {
        QPixmap pixmap(side,side);
        pixmap.fill(Qt::transparent);
        QPainter painter(&pixmap);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setBrush(QBrush(image));
        painter.setPen(Qt::NoPen);
        painter.drawEllipse(pixmap.rect());
        painter.end();
        return QIcon(pixmap);
    }
    void refresh() {
        const auto value = prefs.value(key(current)).toString();
        const auto text = value.startsWith("initials:") ? value.mid(9) : QString();
        if (initials->text() != text) initials->setText(text);
        const bool loading = !current.isEmpty() && picking == current;
        choose->setEnabled(picking.isEmpty());
        reset->setEnabled(!value.isEmpty() || loading);
        status->setText(loading ? tr("Loading picture…") : QString());
        status->setVisible(loading);
        preview->setPixmap(icon(current,user).pixmap(preview->size(),devicePixelRatioF()));
    }
    void replace(const QByteArray &id,const QString &value,bool local,const QImage &image = {},const QString &baselineKey = {}) {
        pending.remove(id);
        if (id == picking) picking.clear();
        if (image.isNull()) pictures.remove(id);
        else pictures.insert(id,picture(image));
        prefs.setValue(key(id),value);
        if (!baselineKey.isEmpty()) {
            auto baseline = QJsonDocument::fromJson(prefs.value(baselineKey).toByteArray()).object();
            baseline.insert("avatar." + QString::fromLatin1(id.toBase64()),value);
            prefs.setValue(baselineKey,QJsonDocument(baseline).toJson(QJsonDocument::Compact));
        }
        if (current == id) refresh();
        else choose->setEnabled(picking.isEmpty());
        if (updated) updated(id,local);
    }
    // Each owner has an independent ticket. A later reset, monogram or
    // picture supersedes the in-flight decode without affecting other owners.
    void load(const QByteArray &id,QString input,bool local,QString baselineKey = {}) {
        const auto ticket = ++serial;
        pending[id] = ticket;
        if (local) {
            picking = id;
            refresh();
        }
        pool.start([this,id,ticket,input,local,baselineKey] {
            auto value = local ? thumbnail(input) : input;
            auto image = decode(value);
            QMetaObject::invokeMethod(this,[this,id,ticket,image,value,local,baselineKey] {
                if (pending.value(id) != ticket) return;
                if (!image.isNull()) return replace(id,value,local,image,baselineKey);
                pending.remove(id);
                if (local) {
                    picking.clear();
                    choose->setEnabled(true);
                    if (current == id) {
                        refresh();
                        status->setText(tr("Could not read this picture. Choose a smaller JPEG or PNG."));
                        status->show();
                    }
                }
            }, Qt::QueuedConnection);
        });
    }

public:
    static QString key(const QByteArray &id) { return "avatar/" + QString::fromLatin1(id.toHex()); }
    static QImage decode(const QString &value) {
        if (!value.startsWith("jpeg:") || value.size() > maxValue) return {};
        const auto encoded = value.mid(5).toLatin1();
        auto bytes = QByteArray::fromBase64(encoded,QByteArray::AbortOnBase64DecodingErrors);
        if (bytes.isEmpty() || bytes.size() > jpegLimit || bytes.toBase64() != encoded ||
            !bytes.startsWith("\xff\xd8") || !bytes.endsWith("\xff\xd9")) return {};
        QBuffer buffer(&bytes);
        buffer.open(QIODevice::ReadOnly);
        QImageReader reader(&buffer,"jpeg");
        reader.setAutoDetectImageFormat(false);
        if (reader.size() != QSize(side,side)) return {};
        auto image = reader.read();
        return image.size() == QSize(side,side) ? image : QImage{};
    }
    static QString thumbnail(const QString &path) {
        QFile file(path);
        QFileInfo info(file);
        if (!info.isFile() || info.isSymLink() || info.size() > fileLimit || !file.open(QIODevice::ReadOnly)) return {};
        auto data = file.read(fileLimit+1);
        if (data.isEmpty() || data.size() > fileLimit) return {};
        QBuffer buffer(&data);
        buffer.open(QIODevice::ReadOnly);
        const bool png = data.startsWith("\x89PNG\r\n\x1a\n");
        if (!png && (!data.startsWith("\xff\xd8") || !data.endsWith("\xff\xd9"))) return {};
        QImageReader reader(&buffer,png ? "png" : "jpeg");
        reader.setAutoDetectImageFormat(false);
        reader.setAutoTransform(true);
        const auto size = reader.size();
        if (size.isEmpty() || qMax(size.width(),size.height()) > 16384 ||
            qint64(size.width())*size.height() > 24000000) return {};
        if (qMin(size.width(),size.height()) > 288)
            reader.setScaledSize(size.scaled(288,288,Qt::KeepAspectRatioByExpanding));
        auto image = reader.read();
        if (image.isNull()) return {};
        const int crop = qMin(image.width(),image.height());
        QImage square(side,side,QImage::Format_RGB32);
        square.fill(Qt::white);
        QPainter painter(&square);
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        painter.drawImage(square.rect(),image,QRect((image.width()-crop)/2,(image.height()-crop)/2,crop,crop));
        painter.end();
        for (int quality : {88,75,60}) {
            QBuffer out;
            out.open(QIODevice::WriteOnly);
            if (square.save(&out,"JPEG",quality) && out.size() <= jpegLimit)
                return "jpeg:" + QString::fromLatin1(out.data().toBase64());
        }
        return {};
    }
    std::function<void(const QByteArray &,bool)> updated;
    explicit MailProfile(QSettings &settings) : prefs(settings) {
        pool.setMaxThreadCount(1);
        const int unit = fontMetrics().height();
        auto controls = new QVBoxLayout(this);
        controls->setContentsMargins(0,0,0,0);
        preview->setFixedSize(4*unit,4*unit);
        preview->setAccessibleName(tr("Profile picture"));
        controls->addWidget(preview,0,Qt::AlignHCenter);
        initials->setObjectName("mailInitials");
        initials->setAccessibleName(tr("Monogram"));
        initials->setPlaceholderText(tr("1 or 2 initials"));
        initials->setValidator(new QRegularExpressionValidator(QRegularExpression(R"([^\p{Z}\p{Cc}]{0,2})"),initials));
        choose->setObjectName("mailChoosePicture");
        reset->setObjectName("mailResetPicture");
        controls->addWidget(choose);
        controls->addWidget(initials);
        controls->addWidget(reset);
        controls->addWidget(status);
        status->setWordWrap(true);
        status->hide();
        setMaximumWidth(16*unit);
        connect(initials,&QLineEdit::textEdited,this,[this](const QString &text) {
            if (!current.isEmpty() && (text.isEmpty() || monogram(text)))
                replace(current,text.isEmpty() ? QStringLiteral("") : "initials:"+text,true);
        });
        connect(reset,&QPushButton::clicked,this,[this] {
            if (!current.isEmpty()) replace(current,QStringLiteral(""),true);
        });
        connect(choose,&QPushButton::clicked,this,[this] {
            const auto id=current;
            if (id.isEmpty()) return;
            const auto path=QFileDialog::getOpenFileName(this,tr("Choose picture"),{},tr("Pictures (*.png *.jpg *.jpeg)"));
            if (!path.isEmpty() && id==current) load(id,path,true);
        });
    }
    ~MailProfile() override { pool.clear(); pool.waitForDone(); }
    void bind(const QByteArray &id,const QString &email) {
        current=id;
        user=email;
        refresh();
    }
    void apply(const QByteArray &id,const QString &value,const QString &baselineKey = {}) {
        if (id.isEmpty() || id == picking || value.size() > maxValue) return;
        if (!pending.contains(id) && prefs.contains(key(id)) && prefs.value(key(id)).toString() == value &&
            (!value.startsWith("jpeg:") || pictures.contains(id))) return;
        if (value.isEmpty() || (value.startsWith("initials:") && monogram(value.mid(9))))
            replace(id,value,false,{},baselineKey);
        else if (value.startsWith("jpeg:"))
            load(id,value,false,baselineKey);
    }
    QIcon icon(const QByteArray &id,const QString &email) {
        if (pictures.contains(id)) return pictures.value(id);
        const auto value=prefs.value(key(id)).toString();
        if (value.startsWith("jpeg:") && !pending.contains(id)) apply(id,value);
        if (value.startsWith("initials:") && monogram(value.mid(9)))
            return smallthingz::bettermail::accountAvatar(value.mid(9));
        return smallthingz::bettermail::accountAvatar(email);
    }
};
