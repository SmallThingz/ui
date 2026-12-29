#pragma once
#include <QtWidgets>
#include "reader_frames.hpp"
#include "reader_colors.hpp"
#include "reader_actions.hpp"
#include <atomic>
#include <memory>
#include <optional>
#include <functional>
#include <cmath>

namespace MailReaderRasterCache {
inline constexpr quint64 MaxBytes=16 * 1024 * 1024;
inline constexpr bool canRetain(quint64 used, quint64 bytes, bool stableResolution) {
    return stableResolution && used <= MaxBytes && bytes <= MaxBytes - used;
}
}

// Do not fall back to QTextDocument's filesystem, resource or URL providers.
// A valid empty value also stops fallback to the application's default provider.
class PassiveDocument final : public QTextDocument {
    QVector<MailReaderFrames::Registered> presentationFrames;
    QVector<MailReaderActions::Registered> actionFrames;
    QColor actionFallback;
    // A stock missing-image placeholder is a real QImage for native layout,
    // so remember which exact admitted URIs produced it, not another raster.
    QSet<QUrl> unavailableRasters;
    QImage missingRaster;
    quint64 cachedRasterBytes=0;

    // Qt's native decoder is authoritative for the pixels it will paint. Rust's
    // typed image projection preserves a bounded alt even when a cached raster
    // replaced its textual fallback, but a matching file signature alone is
    // not a successful decode. Restore the admitted label to the *same* web
    // anchor only when this document cannot load that local raster. This runs
    // on the existing image-document worker, before the document is installed.
    // Within the document's bounded image cache budget the successful native
    // decode is reused by later layout and paint. No separate decoder or cache.
    void restoreUnavailableLinkedImages() {
        struct Missing {
            int position;
            QString alt;
            QTextCharFormat format;
        };
        QVector<Missing> missing;
        for (auto block = begin(); block.isValid(); block = block.next()) {
            for (auto i = block.begin(); !i.atEnd(); ++i) {
                const auto fragment = i.fragment();
                if (!fragment.isValid()) continue;
                const auto format = fragment.charFormat();
                if (!format.isImageFormat() || !format.isAnchor()) continue;
                const auto image = format.toImageFormat();
                const auto alt = image.stringProperty(QTextFormat::ImageAltText);
                if (alt.size() > 512 || alt.trimmed().isEmpty()) continue;
                const auto href = format.anchorHref();
                const auto url = QUrl(href, QUrl::StrictMode);
                if (href.toUtf8().size() > 2048 || !url.isValid() || url.host().isEmpty() ||
                    !url.userInfo().isEmpty() || (url.scheme() != "http" && url.scheme() != "https"))
                    continue;
                const auto source = image.name();
                if (!(source.startsWith("data:image/png;base64,") ||
                      source.startsWith("data:image/jpeg;base64,") ||
                      source.startsWith("data:image/gif;base64,") ||
                      source.startsWith("data:image/webp;base64,"))) continue;
                // The normal document resource loader enforces the existing
                // format, encoded-size and pixel limits. Never try the network,
                // an alternate provider or an unlinked/unknown image here.
                const QUrl key(source, QUrl::StrictMode);
                const auto decoded = resource(ImageResource, key);
                if (!unavailableRasters.contains(key) && !decoded.value<QImage>().isNull())
                    continue;
                QTextCharFormat link = format;
                link.setObjectType(QTextFormat::NoObject);
                for (const int property : {QTextFormat::ObjectIndex, QTextFormat::ImageName,
                         QTextFormat::ImageTitle, QTextFormat::ImageAltText, QTextFormat::ImageWidth,
                         QTextFormat::ImageHeight, QTextFormat::ImageQuality, QTextFormat::ImageMaxWidth})
                    link.clearProperty(property);
                // A plain text fragment (not new HTML) cannot smuggle attributes.
                // Normalise the alt's whitespace as an ordinary HTML label.
                const auto text = alt.simplified();
                for (int n = 0; n < fragment.length(); ++n)
                    missing.push_back({fragment.position() + n, text, link});
            }
        }
        // Replacing a non-renderable object by its label changes document
        // positions. Walk back-to-front so every original occurrence is exact.
        for (auto i = missing.crbegin(); i != missing.crend(); ++i) {
            QTextCursor cursor(this);
            cursor.setPosition(i->position);
            cursor.movePosition(QTextCursor::NextCharacter, QTextCursor::KeepAnchor);
            if (cursor.selectedText() == QString(QChar::ObjectReplacementCharacter))
                cursor.insertText(i->alt, i->format);
        }
    }
public:
    explicit PassiveDocument(QObject *owner) : QTextDocument(owner) {}

    const QVector<MailReaderActions::Registered> &readerActions() const { return actionFrames; }

    void resizePresentationFrames(qreal viewportWidth) {
        MailReaderFrames::resize(presentationFrames,viewportWidth-2*documentMargin());
        MailReaderActions::style(actionFrames,viewportWidth-2*documentMargin(),actionFallback);
    }

    void setTypedHtml(const QString &html,QColor fallback=QColor(Qt::black)) {
        presentationFrames.clear();
        actionFrames.clear();
        actionFallback=fallback;
        const bool localImages=html.contains("data:image/");
        const auto frames=MailReaderFrames::prepare(html);
        const QString &framed=frames.frames.isEmpty()?html:frames.html;
        const auto actions=MailReaderActions::prepare(framed);
        if(!actions.actions.isEmpty()) {
            auto combined=frames;
            bool compatible=frames.frames.isEmpty()||frames.tableCount==actions.originalTableOrdinals.size();
            if(compatible) {
                combined.tableCount=actions.tableCount;
                for(auto &f:combined.frames) {
                    if(f.ordinal<0||f.ordinal>=actions.originalTableOrdinals.size()){compatible=false;break;}
                    f.ordinal=actions.originalTableOrdinals[f.ordinal];
                }
            }
            if(compatible){
                setHtml(actions.html);
                auto registeredActions=MailReaderActions::registerTables(*this,actions);
                auto registeredFrames=MailReaderFrames::registerTables(*this,combined);
                if(registeredActions.size()==actions.actions.size()&&registeredFrames.size()==combined.frames.size()){
                    actionFrames=std::move(registeredActions);
                    presentationFrames=std::move(registeredFrames);
                    if(localImages)restoreUnavailableLinkedImages();
                    resizePresentationFrames(textWidth());
                    return;
                }
            }
            // Do not use guessed table identity. Restore the old frame-only
            // import (or original text), never a half-mapped action.
        }
        if(frames.frames.isEmpty()){setHtml(html);if(localImages)restoreUnavailableLinkedImages();return;}
        setHtml(frames.html);
        presentationFrames=MailReaderFrames::registerTables(*this,frames);
        if(presentationFrames.size()!=frames.frames.size()){
            presentationFrames.clear();setHtml(html);if(localImages)restoreUnavailableLinkedImages();return;
        }
        if(localImages)restoreUnavailableLinkedImages();
        resizePresentationFrames(textWidth());
    }

protected:
    QVariant loadResource(int type, const QUrl &url) override {
        if (type != ImageResource || url.scheme() != "data") return QByteArray{};
        const auto uri = url.toEncoded();
        const auto comma = uri.indexOf(',');
        const auto header = uri.left(comma);
        if (comma < 0 || uri.size() > 3 * 1024 * 1024 || !header.startsWith("data:image/") ||
            !header.endsWith(";base64")) return QByteArray{};
        const auto format = header.sliced(11).chopped(7);
        if (format != "png" && format != "jpeg" && format != "gif" && format != "webp")
            return QByteArray{};
        // The overriding loader must explicitly populate the document cache:
        // QTextDocument::resource() does not cache this return automatically.
        // Keep the same stock Qt missing-image picture for failed data rasters;
        // returning an empty byte array makes QTextImageHandler repeatedly try
        // to decode it/fall back to a file name. A null QImage would bypass the
        // placeholder's useful dimensions and paint. No additional image cache.
        const auto cacheRaster = [this, &url](QImage decoded, bool stableResolution) -> QVariant {
            if (decoded.isNull()) {
                unavailableRasters.insert(url);
                if (missingRaster.isNull()) {
                    static const QImage placeholder(QStringLiteral(":/qt-project.org/styles/commonstyle/images/file-16.png"));
                    missingRaster = placeholder;
                    // The Qt resource normally exists. If a platform omits
                    // it, provide a tiny local glyph with valid dimensions
                    // instead of a null image or another resource lookup.
                    if (missingRaster.isNull()) {
                        missingRaster = QImage(16, 16, QImage::Format_ARGB32_Premultiplied);
                        missingRaster.fill(Qt::transparent);
                        QPainter painter(&missingRaster);
                        painter.setPen(actionFallback.isValid() ? actionFallback : QColor(Qt::gray));
                        painter.drawRect(1, 1, 13, 13);
                        painter.drawLine(4, 4, 11, 11);
                        painter.drawLine(11, 4, 4, 11);
                    }
                }
                decoded = missingRaster;
                addResource(ImageResource, url, decoded);
            } else {
                const auto bytes = quint64(decoded.sizeInBytes());
                // Do not retain every decompressed picture in a large mail.
                // Over-budget pictures still use the same transient decode
                // and render at the existing size/quality.
                if (MailReaderRasterCache::canRetain(cachedRasterBytes,bytes,stableResolution)) {
                    addResource(ImageResource, url, decoded);
                    cachedRasterBytes += bytes;
                }
            }
            return decoded;
        };
        auto bytes = QByteArray::fromBase64(uri.mid(comma + 1), QByteArray::AbortOnBase64DecodingErrors);
        QBuffer buffer(&bytes);
        buffer.open(QIODevice::ReadOnly);
        QImageReader image(&buffer, format);
        image.setAutoDetectImageFormat(false);
        const auto size = image.size();
        if (size.isEmpty() || qint64(size.width()) * size.height() > 8000000) return cacheRaster({}, false);
        constexpr int maxDecodeWidth=1200;
        const int width = qBound(240, int(textWidth() - 2 * documentMargin()), maxDecodeWidth);
        if (size.width() > width) image.setScaledSize(size.scaled(width, size.height(), Qt::KeepAspectRatio));
        // A narrow document must not permanently cache a downsampled image
        // and then upscale it when the reader widens. Cache an intrinsic
        // decode or the existing maximum-resolution decode; smaller scaled
        // images retain the old transient, viewport-aware path.
        return cacheRaster(image.read(), size.width() <= width || width == maxDecodeWidth);
    }
};

class MessageReader final : public QTextBrowser {
    QThreadPool parser;
    std::atomic_uint64_t revision{0};
    QString richSource;
    QPalette sourcePalette;
    bool preparing = false;
    bool explicitPlain = false;
    struct ActionPress {
        QPointer<QTextDocument> document;
        QPointer<QTextTable> table;
        quint64 generation=0;
        QString href;
        QRectF rect;
        QPoint start;
        bool canceled=false;
    };
    std::optional<ActionPress> actionPress;

    // Map actual native table bounds via the same QTextEdit cursor transform
    // used by its native link hit testing (handles scroll and RTL offsets).
    std::optional<QRectF> actionRect(QTextTable *table) const {
        if(!table||table->document()!=document())return std::nullopt;
        const auto cell=table->cellAt(0,0);
        const auto cursor=cell.firstCursorPosition();
        const auto block=cursor.block();auto *layout=block.layout();
        auto *lay=document()->documentLayout();
        if(!layout||!lay)return std::nullopt;
        const auto line=layout->lineForTextPosition(cursor.position()-block.position());
        if(!line.isValid())return std::nullopt;
        const auto box=lay->blockBoundingRect(block);
        const QPointF native(box.left()+line.cursorToX(cursor.position()-block.position()),box.top()+line.y());
        const auto display=cursorRect(cursor);
        const auto outer=MailReaderActions::outerRect(table);
        if(!outer)return std::nullopt;
        auto rect=outer->translated(QPointF(display.topLeft())-native);
        if(!rect.isValid()||!std::isfinite(rect.x())||!std::isfinite(rect.y())||!std::isfinite(rect.width())||!std::isfinite(rect.height()))return std::nullopt;
        return rect.adjusted(1,1,-1,-1); // integer cursor mapping rounds by <=1px
    }
    std::optional<ActionPress> paddingAction(const QPoint &p) const {
        if(!printReady()||textCursor().hasSelection()||!anchorAt(p).isEmpty())return std::nullopt;
        const auto *doc=dynamic_cast<const PassiveDocument *>(document());
        if(!doc)return std::nullopt;
        std::optional<ActionPress> result;
        for(const auto &a:doc->readerActions()){
            if(!a.table)continue;
            if(auto rect=actionRect(a.table);rect&&rect->contains(p)){
                if(result)return std::nullopt; // no overlapping targets
                result=ActionPress{document(),a.table,revision.load(),a.spec.href,*rect,p,false};
            }
        }
        return result;
    }
    void confirmWebAddress(const QUrl &url) {
        if (!url.isValid() || url.host().isEmpty() || !url.userInfo().isEmpty() ||
            (url.scheme() != "http" && url.scheme() != "https")) return;
        // Show the encoded destination independently of the sender's link text.
        const auto address = url.toString(QUrl::FullyEncoded);
        if (onWebAddress) return onWebAddress(address);
        QDialog dialog(this);
        dialog.setWindowTitle(tr("Web address"));
        QVBoxLayout layout(&dialog);
        QPlainTextEdit preview(address);
        preview.setReadOnly(true);
        preview.setAccessibleName(dialog.windowTitle());
        preview.setWordWrapMode(QTextOption::WrapAnywhere);
        preview.setMaximumHeight(preview.fontMetrics().lineSpacing() * 6);
        layout.addWidget(&preview);
        QDialogButtonBox actions(QDialogButtonBox::Cancel);
        actions.addButton(tr("Copy link"), QDialogButtonBox::AcceptRole);
        connect(&actions, &QDialogButtonBox::accepted, &dialog, &QDialog::accept);
        connect(&actions, &QDialogButtonBox::rejected, &dialog, &QDialog::reject);
        layout.addWidget(&actions);
        if (dialog.exec() == QDialog::Accepted) QApplication::clipboard()->setText(address);
    }


    void install(PassiveDocument *next, bool preserveScroll) {
        const int offset = preserveScroll ? verticalScrollBar()->value() : 0;
        QPointer<QTextDocument> old(document());
        next->setParent(this);
        // Text size can change while a large message is being parsed.
        if (next->defaultFont() != font()) next->setDefaultFont(font());
        setDocument(next);
        next->resizePresentationFrames(viewport()->width());
        if (old && old->parent() == this) old->deleteLater();
        if (offset) verticalScrollBar()->setValue(offset);
    }

    void prepare(QString text, bool html, bool preserveScroll, bool heading = true) {
        const auto id = ++revision;
        parser.clear();
        const auto margin = document()->documentMargin();
        const auto face = font();
        const auto options = document()->defaultTextOption();
        richSource = html ? text : QString{};
        sourcePalette = palette();
        const auto colors = sourcePalette;
        const auto actionColor = colors.color(QPalette::Text);
        const auto width = viewport()->width();
        const bool async = (backgroundRendering && !text.isEmpty()) ||
            text.size() > (html ? 8192 : 32768) || (html && text.contains("data:image/"));
        preparing = async;
        if (async && !preserveScroll && !document()->isEmpty()) {
            auto blank = new PassiveDocument(this);
            blank->setDocumentMargin(margin);
            blank->setDefaultTextOption(options);
            install(blank, false);
        }
        auto build = [=] {
            auto doc = std::make_unique<PassiveDocument>(nullptr);
            doc->setUndoRedoEnabled(false);
            doc->setDefaultFont(face);
            doc->setDefaultTextOption(options);
            doc->setDocumentMargin(margin);
            doc->setTextWidth(width);
            if (html && colors.color(QPalette::Base).lightness() < actionColor.lightness()) {
                const auto link = MailReaderColors::ink(colors.color(QPalette::Link), colors.color(QPalette::Base));
                doc->setDefaultStyleSheet(QStringLiteral("a { color: %1; }").arg(link.name()));
                doc->setTypedHtml(MailReaderColors::adapt(text, colors), actionColor);
            } else if (html) doc->setTypedHtml(text, actionColor);
            else {
                doc->setPlainText(text);
                if (heading && !text.isEmpty()) {
                    QTextCursor title(doc.get());
                    title.select(QTextCursor::BlockUnderCursor);
                    QTextCharFormat heading;
                    heading.setFontWeight(QFont::DemiBold);
                    heading.setProperty(QTextFormat::FontSizeAdjustment, 1);
                    title.mergeCharFormat(heading);
                }
            }
            return doc;
        };
        if (!async) {
            install(build().release(), preserveScroll);
            if (onPrintReadinessChanged) onPrintReadinessChanged();
            return;
        }
        if (onPrintReadinessChanged) onPrintReadinessChanged();
        viewport()->update();
        auto gui = thread();
        // Only the worker touches this document until it has been moved to the UI thread.
        parser.start([this, gui, id, build, preserveScroll] {
            auto doc = build();
            if (id != revision) return;
            (void)doc->size(); // Resolve text layout and embedded rasters off the UI thread.
            if (id != revision) return;
            doc->moveToThread(gui);
            QMetaObject::invokeMethod(this, [this, id, preserveScroll, doc = std::move(doc)]() mutable {
                if (id != revision) return;
                preparing = false;
                install(doc.release(), preserveScroll);
                if (onPrintReadinessChanged) onPrintReadinessChanged();
            }, Qt::QueuedConnection);
        });
    }

public:
    struct PrintDocument {
        QPointer<QTextDocument> document;
        quint64 generation;
        int anchor, position;
        bool hasSelection() const { return anchor != position; }
    };

    // The reader can replace its QTextDocument without changing the admitted
    // message JSON (for example, when cached images finish rendering).
    // Never print a different document/cursor than the dialog admitted.
    std::function<void()> onPrintReadinessChanged;
    std::function<void(int)> navigate;
    std::function<void(const QString &)> onWebAddress;
    // Interactive mailboxes can keep even short message layout off the input thread.
    bool backgroundRendering = false;
    bool printReady() const { return !preparing && !document()->isEmpty(); }
    std::optional<PrintDocument> capturePrint() const {
        if (!printReady()) return std::nullopt;
        const auto cursor = textCursor();
        return PrintDocument{document(), revision.load(), cursor.anchor(), cursor.position()};
    }
    bool admitsPrint(const PrintDocument &origin) const {
        if (!printReady() || !origin.document || origin.document.data() != document() ||
            origin.generation != revision.load()) return false;
        const auto cursor = textCursor();
        return cursor.anchor() == origin.anchor && cursor.position() == origin.position;
    }

    MessageReader() {
        viewport()->grabGesture(Qt::SwipeGesture);
        parser.setMaxThreadCount(1);
        setDocument(new PassiveDocument(this));
        setOpenLinks(false);
        setOpenExternalLinks(false);
        setAcceptDrops(false);
        setUndoRedoEnabled(false);
        setTextInteractionFlags(Qt::TextBrowserInteraction | Qt::TextSelectableByKeyboard);
        connect(this, &QTextBrowser::anchorClicked, this, &MessageReader::confirmWebAddress);
        for(auto *scroll:{horizontalScrollBar(),verticalScrollBar()})
            connect(scroll,&QScrollBar::valueChanged,this,[this]{if(actionPress)actionPress->canceled=true;});
    }

    ~MessageReader() override {
        ++revision;
        parser.clear();
        parser.waitForDone();
    }

    void display(const QJsonObject &state) {
        explicitPlain = false;
        const auto rich = state.value("rich").toString();
        if (!rich.isEmpty()) prepare(rich, true, false);
        else prepare(state.value("body").toString(), false, false);
    }

    // The passive source route returns actual body text, not our synthetic
    // metadata heading. Preserve first paragraph and blank lines verbatim.
    void displayPlain(const QString &text) {
        explicitPlain = true;
        prepare(text, false, false, false);
    }

    void showImages(const QString &html) {
        if (html == richSource) return;
        prepare(html, true, true);
    }

    QString emptyStateText() const {
        return explicitPlain ? tr("No plain text content") : tr("Select a message");
    }

    QVariant loadResource(int, const QUrl &) override { return QByteArray{}; }

protected:
    void changeEvent(QEvent *event) override {
        QTextBrowser::changeEvent(event);
        if (event->type() == QEvent::PaletteChange && !richSource.isEmpty() && sourcePalette != palette())
            prepare(richSource, true, true);
    }
    void mousePressEvent(QMouseEvent *event) override {
        if(actionPress&&event->button()!=Qt::LeftButton){actionPress->canceled=true;event->accept();return;}
        actionPress.reset();
        if(event->button()==Qt::LeftButton&&event->modifiers()==Qt::NoModifier&&
           event->buttons()==Qt::LeftButton) {
            actionPress=paddingAction(event->position().toPoint());
            if(actionPress){event->accept();return;}
        }
        QTextBrowser::mousePressEvent(event);
    }
    void mouseMoveEvent(QMouseEvent *event) override {
        if(actionPress) {
            const auto p=event->position().toPoint();
            if((p-actionPress->start).manhattanLength()>=QApplication::startDragDistance()||
                !actionPress->rect.contains(p)||event->buttons()!=Qt::LeftButton||event->modifiers()!=Qt::NoModifier)
                actionPress->canceled=true;
            event->accept();return;
        }
        QTextBrowser::mouseMoveEvent(event);
    }
    void mouseReleaseEvent(QMouseEvent *event) override {
        if(actionPress){
            const auto press=std::exchange(actionPress,std::nullopt);
            const auto p=event->position().toPoint();
            // New message, document replacement, resize, scroll, a drag,
            // selection or a different target cannot turn into navigation.
            if(!press->canceled&&event->button()==Qt::LeftButton&&event->buttons()==Qt::NoButton&&event->modifiers()==Qt::NoModifier&&
                (p-press->start).manhattanLength()<QApplication::startDragDistance()&&
                press->document&&press->document==document()&&press->table&&press->generation==revision.load()){
                auto current=paddingAction(p);
                if(current&&current->table==press->table&&current->href==press->href&&current->rect==press->rect){
                    event->accept();
                    confirmWebAddress(QUrl(current->href,QUrl::StrictMode));
                    return;
                }
            }
            event->accept();return;
        }
        QTextBrowser::mouseReleaseEvent(event);
    }
    void mouseDoubleClickEvent(QMouseEvent *event) override {
        if(actionPress){actionPress->canceled=true;event->accept();return;}
        QTextBrowser::mouseDoubleClickEvent(event);
    }
    bool viewportEvent(QEvent *event) override {
        if (event->type() == QEvent::Gesture && navigate) {
            auto *gestures = static_cast<QGestureEvent *>(event);
            auto *swipe = static_cast<QSwipeGesture *>(gestures->gesture(Qt::SwipeGesture));
            if (swipe && swipe->verticalDirection() == QSwipeGesture::NoDirection &&
                swipe->horizontalDirection() != QSwipeGesture::NoDirection) {
                if (actionPress) actionPress->canceled = true;
                if (swipe->state() == Qt::GestureFinished)
                    navigate(swipe->horizontalDirection() == QSwipeGesture::Left ? 1 : -1);
                gestures->accept(swipe);
                return true;
            }
        }
        if(actionPress&&(event->type()==QEvent::UngrabMouse||event->type()==QEvent::Leave||event->type()==QEvent::Hide))
            actionPress->canceled=true;
        return QTextBrowser::viewportEvent(event);
    }
    void focusOutEvent(QFocusEvent *event) override {
        if(actionPress)actionPress->canceled=true;
        QTextBrowser::focusOutEvent(event);
    }
    void resizeEvent(QResizeEvent *event) override {
        if(actionPress)actionPress->canceled=true;
        QTextBrowser::resizeEvent(event);
        if (auto *doc=dynamic_cast<PassiveDocument *>(document()))
            doc->resizePresentationFrames(viewport()->width());
    }

    void paintEvent(QPaintEvent *event) override {
        QTextBrowser::paintEvent(event);
        if (preparing || !document()->isEmpty()) return;
        QPainter painter(viewport());
        painter.setPen(palette().color(QPalette::PlaceholderText));
        painter.drawText(viewport()->rect().adjusted(12, 0, -12, 0),
            Qt::AlignCenter | Qt::TextWordWrap, emptyStateText());
    }

    void doSetSource(const QUrl &, QTextDocument::ResourceType) override {}
};
