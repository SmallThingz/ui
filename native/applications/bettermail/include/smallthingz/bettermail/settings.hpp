#pragma once
#include <QtWidgets>
#include <smallthingz/desktop_ui.hpp>
#include <smallthingz/bettermail/list_presentation.hpp>
#include "cache_presentation.hpp"
#include "settings_icon.hpp"
#include "mail_profile.hpp"
#include <smallthingz/wrapped_selectable_text.hpp>
#include <algorithm>
#include <atomic>
#include <memory>
#include <limits>
#include <utility>

class MailSettings final : public QWidget {
    using Glyph = smallthingz::bettermail::SettingsGlyph;
    QSettings prefs{"SmallThingz", "BetterMail"};
    smallthingz::DesktopUi &desktopUi;
    enum Section { General, Accounts, Storage };
    // A form's native minimum is meaningful; its decorative page gutter is not.
    // Retain the normal inset whenever it fits, then yield only the horizontal
    // gutter before allowing unavoidable scroll for genuinely oversized controls.
    class SettingsPageScroll final : public QScrollArea {
        QVBoxLayout *pageLayout = nullptr;
        const int preferredInset;
        bool insetPending = false;

        void queueInsetFit() {
            if (insetPending || !pageLayout) return;
            insetPending = true;
            QTimer::singleShot(0, this, [this] {
                insetPending = false;
                const auto margins = pageLayout->contentsMargins();
                const int innerMinimum = qMax(0, pageLayout->minimumSize().width()
                    - margins.left() - margins.right());
                const int inset = qMin(preferredInset, qMax(0, viewport()->width() - innerMinimum) / 2);
                if (margins.left() != inset || margins.right() != inset)
                    pageLayout->setContentsMargins(inset, margins.top(), inset, margins.bottom());
            });
        }

    protected:
        bool viewportEvent(QEvent *event) override {
            const bool handled = QScrollArea::viewportEvent(event);
            if (event->type() == QEvent::Resize || event->type() == QEvent::Show)
                queueInsetFit();
            return handled;
        }
        bool eventFilter(QObject *watched, QEvent *event) override {
            if (watched == widget() && (event->type() == QEvent::LayoutRequest ||
                    event->type() == QEvent::FontChange || event->type() == QEvent::StyleChange))
                queueInsetFit();
            return QScrollArea::eventFilter(watched, event);
        }

    public:
        explicit SettingsPageScroll(int unit) : preferredInset(unit) {
            setWidgetResizable(true);
            setFrameShape(QFrame::NoFrame);
            auto *content = new QWidget;
            pageLayout = new QVBoxLayout(content);
            pageLayout->setContentsMargins(unit, unit / 2, unit, unit / 2);
            pageLayout->setSpacing(unit / 2);
            setWidget(content);
            queueInsetFit();
        }
        QVBoxLayout *contentLayout() const { return pageLayout; }
    };
    QListWidget *navigation = new QListWidget;
    QComboBox *compactNavigation = new QComboBox;
    QStackedWidget *sectionPages = new QStackedWidget;
    std::array<QScrollArea *, 3> sectionScrolls{};
    int navigationWidth = 0;
    bool navigationReady = false;
    int selectedSection = General;

    void showSection(int row) {
        if (row < General || row > Storage || row == selectedSection) return;
        if (selectedSection == Storage) {
            if (scanWork || !pendingScanPath.isEmpty()) storageStatus(tr("Not calculated"));
            cancelStorageScan();
            interruptedStorage = false;
        }
        closeAccountForm();
        selectedSection = row;
        {
            QSignalBlocker wide(navigation), narrow(compactNavigation);
            navigation->setCurrentRow(row);
            compactNavigation->setCurrentIndex(row);
        }
        sectionPages->setCurrentIndex(row);
        if (row == Storage && isVisible()) refreshStorage();
    }

    void measureNavigation() {
        const auto metrics = fontMetrics();
        const int unit = metrics.height();
        const int icon = qMax(unit, style()->pixelMetric(QStyle::PM_SmallIconSize, nullptr, this));
        const int padding = qMax(2 * unit, 4 * style()->pixelMetric(QStyle::PM_FocusFrameHMargin, nullptr, this));
        int width = 0;
        for (int i = 0; i < navigation->count(); ++i)
            width = qMax(width, metrics.horizontalAdvance(navigation->item(i)->text()) + icon + padding);
        navigationWidth = qBound(11 * unit, width, 20 * unit);
        navigation->setIconSize(QSize(icon, icon));
        for (int i = 0; i < navigation->count(); ++i)
            navigation->item(i)->setSizeHint(QSize(0, qMax(2 * unit, icon + 8)));
        compactNavigation->setIconSize(QSize(icon, icon));
    }

    void adaptNavigation() {
        if (!navigationReady) return;
        const auto metrics = fontMetrics();
        // Native forms already wrap long labels. Reserve a readable form
        // column, not 29 font *heights* (which prematurely hides the desktop
        // rail at ordinary laptop widths with a larger system font).
        const int formWidth = qMax(22 * metrics.height(), 42 * metrics.averageCharWidth());
        const int chrome = layout() ? layout()->contentsMargins().left() + layout()->contentsMargins().right()
                                          + qMax(0, layout()->spacing()) : 0;
        const bool compact = width() < navigationWidth + formWidth + chrome;
        if (compact == navigation->isHidden()) {
            navigation->setFixedWidth(navigationWidth);
            return;
        }
        const bool transfer = compact ? navigation->hasFocus() : compactNavigation->hasFocus();
        if (compact) navigation->hide();
        navigation->setFixedWidth(navigationWidth);
        if (!compact) navigation->show();
        compactNavigation->setVisible(compact);
        if (transfer) (compact ? static_cast<QWidget *>(compactNavigation)
                                : static_cast<QWidget *>(navigation))->setFocus();
    }

    void resizeEvent(QResizeEvent *event) override {
        QWidget::resizeEvent(event);
        adaptNavigation();
    }
    class CacheRing final : public QLabel {
    public:
        MailCachePresentation::Totals totals{};
        static QColor color(int index, const QPalette &palette) {
            const int hue = qMax(0, palette.highlight().color().hslHue());
            return QColor::fromHsl((hue + index * 90) % 360, 165, palette.window().color().lightness() > 128 ? 105 : 165);
        }
        QSize sizeHint() const override {
            const int side = qMax(10 * fontMetrics().height(), 2 * QLabel::sizeHint().width());
            return {side, side};
        }
        void paintEvent(QPaintEvent *event) override {
            QLabel::paintEvent(event);
            QPainter p(this);
            p.setRenderHint(QPainter::Antialiasing);
            const int side = qMin(width(), height());
            const int stroke = qMax(1, side / 8);
            QRect ring(0, 0, side - stroke - 2, side - stroke - 2);
            ring.moveCenter(rect().center());
            const auto total = MailCachePresentation::total(totals);
            if (!total) {
                p.setPen(QPen(palette().mid().color(), stroke));
                p.drawEllipse(ring);
                return;
            }
            int start = 0;
            double sum = 0;
            for (size_t i = 0; i < totals.size(); ++i) {
                sum += totals[i];
                const int end = qRound(5760. * sum / total);
                p.setPen(QPen(color(i, palette()), stroke, Qt::SolidLine, Qt::FlatCap));
                p.drawArc(ring, 1440 - start, start - end);
                start = end;
            }
        }
    };
    CacheRing *storage = new CacheRing;
    static constexpr size_t visibleKinds = MailCachePresentation::Other;
    struct CacheEntry { qint64 modified, bytes; };
    class CacheItems final : public QAbstractListModel {
        QVector<CacheEntry> entries;
    public:
        using QAbstractListModel::QAbstractListModel;
        int rowCount(const QModelIndex &parent = {}) const override { return parent.isValid() ? 0 : entries.size(); }
        QVariant data(const QModelIndex &index, int role) const override {
            if (role != Qt::DisplayRole || !checkIndex(index, CheckIndexOption::IndexIsValid)) return {};
            const auto &entry = entries.at(index.row());
            const QLocale locale;
            return locale.toString(QDateTime::fromMSecsSinceEpoch(entry.modified), QLocale::ShortFormat)
                + " · " + locale.formattedDataSize(entry.bytes);
        }
        void replace(QVector<CacheEntry> items) {
            beginResetModel();
            entries = std::move(items);
            endResetModel();
        }
    };
    std::array<QToolButton *, visibleKinds> legend{};
    std::array<QLabel *, visibleKinds> categories{};
    std::array<CacheItems *, visibleKinds> inventories{};
    void updateLegend() {
        for (size_t i = 0; i < legend.size(); ++i) {
            QPixmap dot(32, 32);
            dot.fill(Qt::transparent);
            QPainter p(&dot);
            p.setRenderHint(QPainter::Antialiasing);
            p.setPen(Qt::NoPen);
            p.setBrush(CacheRing::color(i, palette()));
            p.drawEllipse(4, 4, 24, 24);
            p.end();
            legend[i]->setIcon(QIcon(dot));
        }
    }
    QComboBox *theme = new QComboBox;
    QSpinBox *textSize = new QSpinBox;
    QComboBox *lines = new QComboBox;
    QComboBox *names = new QComboBox;
    QComboBox *owners = new QComboBox;
    QComboBox *interval = new QComboBox;
    QSpinBox *customMinutes = new QSpinBox;
    QLineEdit *nickname = new QLineEdit;
    QByteArray labelOwner;
    MailProfile *profile = new MailProfile(prefs);
    QListWidget *folderList = new QListWidget;
    smallthingz::WrappedSelectableText *server = new smallthingz::WrappedSelectableText;
    QFormLayout *connections = nullptr;
    QVBoxLayout *accountActions = nullptr;
    QPushButton *addAccount = nullptr;
    QWidget *accountForm = nullptr;
    bool applying = false;
public:
    static QByteArray accountId(const QJsonObject &owner) {
        const auto host = owner.value("host").toString().trimmed().toLower();
        const auto user = owner.value("user").toString().trimmed();
        if (host.isEmpty() || user.isEmpty() || host == "maildir") return {};
        return QCryptographicHash::hash(host.toUtf8() + '\0' + user.toUtf8(), QCryptographicHash::Sha256);
    }
    QIcon accountIcon(const QJsonObject &owner) {
        return profile->icon(accountId(owner),owner.value("user").toString());
    }
    std::function<void(const QByteArray &)> onAvatarChanged;
private:
    static QString labelKey(const QByteArray &id) { return "label/" + QString::fromLatin1(id.toHex()); }
    void saveLabel() {
        if (labelOwner.isEmpty() || !nickname->isModified()) return;
        const auto label = nickname->text().simplified();
        if (!label.isValidUtf16() || label.size() > 60) return;
        prefs.setValue(labelKey(labelOwner), label);
        nickname->setText(label);
        if (onListChange) onListChange(true, false);
        changed();
    }
    static QString refreshKey(const QByteArray &id) {
        return "refresh/" + QString::fromLatin1(id.toHex());
    }
    static QString foldersKey(const QByteArray &id) {
        return "folders/" + QString::fromLatin1(id.toHex());
    }
    static QString folderId(const QJsonObject &folder) {
        const auto key = folder.value("key").toString();
        if (key.isEmpty() || folder.value("unifiedFolder") == "inbox" ||
            folder.value("name").toString().trimmed().compare("inbox", Qt::CaseInsensitive) == 0) return {};
        return QString::fromLatin1(QCryptographicHash::hash(key.toUtf8(), QCryptographicHash::Sha256).toHex());
    }
    void bindFolders() {
        const QSignalBlocker block(folderList);
        folderList->clear();
        const auto hidden = prefs.value(foldersKey(accountId(selectedOwner()))).toStringList();
        for (auto entry : owners->currentData(Qt::UserRole + 1).toJsonArray()) {
            const auto folder = entry.toObject();
            const auto name = folder.value("name").toString();
            const auto id = folderId(folder);
            auto item = new QListWidgetItem(smallthingz::bettermail::folderIcon(name, palette()), name, folderList);
            item->setData(Qt::UserRole, id);
            item->setCheckState(hidden.contains(id) ? Qt::Unchecked : Qt::Checked);
            if (id.isEmpty()) item->setFlags(item->flags() & ~Qt::ItemIsEnabled);
        }
        folderList->parentWidget()->setVisible(folderList->count() > 0);
    }
    void changed() {
        if (!applying && onPreferencesChanged) onPreferencesChanged();
    }
    void bindInterval(int minutes) {
        const QSignalBlocker block(interval), spin(customMinutes);
        const int index = interval->findData(minutes);
        interval->setCurrentIndex(index >= 0 ? index : interval->findData(-1));
        customMinutes->setValue(minutes > 0 ? minutes : 15);
        customMinutes->setVisible(index < 0);
    }
    void saveInterval(int minutes) {
        const auto id = accountId(selectedOwner());
        if (id.isEmpty()) return;
        prefs.setValue(refreshKey(id), minutes);
        changed();
    }
    void bindOwner() {
        const auto owner = selectedOwner();
        owners->parentWidget()->setVisible(!owner.isEmpty());
        bindInterval(refreshMinutes(owner));
        interval->setEnabled(!owner.isEmpty());
        openInbox->setEnabled(!owner.isEmpty());
        bindFolders();
        nickname->setEnabled(!owner.isEmpty());
        const auto id = accountId(owner);
        if (labelOwner != id) saveLabel();
        if (labelOwner != id || (!nickname->isModified() && !nickname->hasFocus()))
            nickname->setText(prefs.value(labelKey(id)).toString());
        labelOwner = id;
        profile->bind(id,owner.value("user").toString());
        nickname->setPlaceholderText(tr("Optional"));
        server->setPlainText(owner.isEmpty() ? tr("No account selected") :
            owner.value("user").toString() + "\n" + owner.value("host").toString() + tr(" · IMAP · TLS · 993"));
    }
    struct StorageScan {
        std::atomic_bool cancelled{false};
        MailCachePresentation::Totals totals{};
        std::array<QVector<CacheEntry>, visibleKinds> items;
    };
    std::shared_ptr<StorageScan> scanWork;
    QString pendingScanPath;
    bool interruptedStorage = false;

    void cancelStorageScan() {
        pendingScanPath.clear();
        if (scanWork) scanWork->cancelled.store(true, std::memory_order_relaxed);
    }

    void startStorageScan() {
        if (scanWork || pendingScanPath.isEmpty()) return;
        auto path = std::exchange(pendingScanPath, QString{});
        auto work = scanWork = std::make_shared<StorageScan>();
        // The worker owns its data only, never widgets; cancellation is checked
        // between entries. One scan at most, with only the latest reopen queued.
        auto *thread = QThread::create([work, path] {
            const QDir root(path);
            QDirIterator entries(path, QDir::Files | QDir::NoSymLinks | QDir::Hidden, QDirIterator::Subdirectories);
            while (!work->cancelled.load(std::memory_order_relaxed) && entries.hasNext()) {
                entries.next();
                const auto info = entries.fileInfo();
                if (!info.isFile()) continue;
                const auto relative = root.relativeFilePath(info.absoluteFilePath());
                const auto kind = MailCachePresentation::category(QStringView(relative));
                if (kind == MailCachePresentation::Other || info.size() <= 0) continue;
                work->totals[kind] = MailCachePresentation::addBytes(work->totals[kind], info.size());
                work->items[kind].append({info.lastModified().toMSecsSinceEpoch(), info.size()});
            }
            for (auto &items : work->items) {
                if (work->cancelled.load(std::memory_order_relaxed)) return;
                std::sort(items.begin(), items.end(), [](const auto &a, const auto &b) { return a.modified > b.modified; });
            }
        });
        connect(thread, &QThread::finished, this, [this, work] {
            if (scanWork != work) return;
            scanWork.reset();
            // Queued completion signal delivers after the worker stops; cancelled
            // work is never displayed, including rapid close/reopen.
            if (!work->cancelled.load(std::memory_order_relaxed) && isVisible() && selectedSection == Storage) {
                const auto &totals = work->totals;
                const QLocale locale;
                for (size_t i = 0; i < categories.size(); ++i) {
                    inventories[i]->replace(std::move(work->items[i]));
                    legend[i]->setVisible(totals[i] > 0);
                    categories[i]->setVisible(totals[i] > 0);
                    categories[i]->setText(locale.formattedDataSize(totals[i]));
                    legend[i]->setAccessibleDescription(categories[i]->text());
                }
                storage->totals = totals;
                storage->update();
                storage->setText(locale.formattedDataSize(MailCachePresentation::total(totals)));
            }
            startStorageScan();
        });
        connect(thread, &QThread::finished, thread, &QObject::deleteLater);
        thread->start();
    }

    void storageStatus(const QString &message) {
        storage->totals = {};
        storage->setText(message);
        for (auto *label : categories) label->hide();
        for (auto *heading : legend) {
            heading->setChecked(false);
            heading->hide();
        }
        for (auto *items : inventories) items->replace({});
    }

    void refreshStorage() {
        interruptedStorage = false;
        cancelStorageScan();
        const auto path = QStandardPaths::writableLocation(QStandardPaths::CacheLocation);
        if (path.isEmpty()) { storageStatus(tr("Unavailable")); return; }
        storageStatus(tr("Calculating…"));
        pendingScanPath = path;
        startStorageScan();
    }

    void applyTheme() {
        using smallthingz::ThemeMode;
        desktopUi.setThemeMode(theme->currentIndex() == 1 ? ThemeMode::Light :
                               theme->currentIndex() == 2 ? ThemeMode::Dark : ThemeMode::System);
    }

    void changeEvent(QEvent *event) override {
        QWidget::changeEvent(event);
        if (navigationReady && event->type() == QEvent::PaletteChange) updateLegend();
        if (navigationReady && (event->type() == QEvent::FontChange || event->type() == QEvent::StyleChange ||
                                event->type() == QEvent::ApplicationFontChange)) {
            measureNavigation();
            adaptNavigation();
        }
    }

    void hideEvent(QHideEvent *event) override {
        if (scanWork || !pendingScanPath.isEmpty()) {
            interruptedStorage = true;
            storageStatus(tr("Not calculated"));
        }
        cancelStorageScan();
        QWidget::hideEvent(event);
    }

    void showEvent(QShowEvent *event) override {
        QWidget::showEvent(event);
        adaptNavigation();
        // A restore without navigation (e.g. after minimizing) must resume
        // cancelled work. Ordinary Settings navigation calls openSettings()
        // immediately after show and clears the flag, avoiding double scans.
        if (interruptedStorage) QMetaObject::invokeMethod(this, [this] {
            if (interruptedStorage && isVisible() && selectedSection == Storage) refreshStorage();
        }, Qt::QueuedConnection);
    }

public:
    QPushButton *backups = new QPushButton(tr("Backup"));
    ~MailSettings() override { cancelStorageScan(); }
    QPushButton *back = new QPushButton(settingsIcon(Glyph::Back), QString());
    QPushButton *openInbox = new QPushButton(settingsIcon(Glyph::Inbox), tr("Open inbox"));
    std::function<void(bool relabel, bool relayout)> onListChange;
    std::function<void(int)> onTextSize;
    std::function<void()> onPreferencesChanged;
    std::function<void(int)> onPageOrder;
    int pageOrder() const {
        const int order = prefs.value("pageOrder", 0).toInt();
        return order >= 0 && order <= 4 ? order : 0;
    }
    void setPageOrder(int value) {
        if (value < 0 || value > 4 || value == pageOrder()) return;
        prefs.setValue("pageOrder", value);
        if (onPageOrder) onPageOrder(value);
        changed();
    }

    bool closeAccountForm() {
        if (!accountForm) return false;
        auto form = std::exchange(accountForm, nullptr);
        form->hide();
        for (auto line : form->findChildren<QLineEdit *>()) line->clear();
        accountActions->removeWidget(form);
        if (addAccount) {
            addAccount->show();
            addAccount->setFocus();
        }
        form->deleteLater();
        return true;
    }
    void showAccountForm(QWidget *form) {
        showSection(Accounts);
        closeAccountForm();
        accountForm = form;
        if (addAccount) addAccount->hide();
        accountActions->insertWidget(1, form);
        form->show();
        QTimer::singleShot(0, form, [this, form] {
            if (form == accountForm) sectionScrolls[Accounts]->ensureWidgetVisible(form);
        });
    }
    QWidget *currentAccountForm() const { return accountForm; }
    void addAccountCommand(QAction *action, const QString &label) {
        addCommand(action, label, false);
        addAccount = new QPushButton(settingsIcon(Glyph::Add), label);
        addAccount->setObjectName("addAccount");
        accountActions->insertWidget(0, addAccount, 0, Qt::AlignLeading);
        connect(addAccount, &QPushButton::clicked, action, &QAction::trigger);
    }
    void addCommand(QAction *action, const QString &label, bool leave = true) {
        auto button = new QPushButton(settingsIcon(leave ? Glyph::Folder : Glyph::Add), label);
        button->setSizePolicy(QSizePolicy::Maximum, QSizePolicy::Fixed);
        connections->insertRow(connections->rowCount() - 1, button);
        button->setEnabled(action->isEnabled());
        connect(action, &QAction::enabledChanged, button, &QPushButton::setEnabled);
        connect(button, &QPushButton::clicked, this, [this, action, leave] {
            if (leave) back->click();
            action->trigger();
        });
    }

    explicit MailSettings(smallthingz::DesktopUi &ui) : desktopUi(ui) {
        const int unit = fontMetrics().height();
        auto outer = new QVBoxLayout(this);
        outer->setContentsMargins(unit / 2, unit / 2, unit / 2, unit / 2);
        outer->setSpacing(unit / 2);
        auto header = new QHBoxLayout;
        auto title = new QLabel(tr("Settings"));
        auto font = title->font();
        font.setPointSizeF(font.pointSizeF() > 0 ? font.pointSizeF() * 1.2 : 12);
        font.setWeight(QFont::DemiBold);
        title->setFont(font);
        title->setAccessibleName(title->text());
        back->setToolTip(tr("Back"));
        back->setAccessibleName(back->toolTip());
        header->addWidget(back);
        header->addWidget(title, 1);
        outer->addLayout(header);
        navigation->setFrameShape(QFrame::NoFrame);
        navigation->setObjectName("mailSettingsNavigation");
        navigation->setAccessibleName(tr("Settings section"));
        navigation->setSelectionMode(QAbstractItemView::SingleSelection);
        navigation->setHorizontalScrollBarPolicy(Qt::ScrollBarAlwaysOff);
        navigation->setTextElideMode(Qt::ElideRight);
        navigation->setUniformItemSizes(true);
        compactNavigation->setObjectName("mailSettingsCompactNavigation");
        compactNavigation->setAccessibleName(navigation->accessibleName());
        compactNavigation->setSizeAdjustPolicy(QComboBox::AdjustToMinimumContentsLengthWithIcon);
        const QStringList sections{tr("General"), tr("Accounts"), tr("Storage")};
        const Glyph icons[]{Glyph::General, Glyph::Account, Glyph::Storage};
        for (int i = 0; i < sections.size(); ++i) {
            auto icon = settingsIcon(icons[i]);
            auto item = new QListWidgetItem(icon, sections[i], navigation);
            item->setToolTip(sections[i]);
            compactNavigation->addItem(icon, sections[i]);
        }
        measureNavigation();
        outer->addWidget(compactNavigation);
        compactNavigation->hide();
        auto body = new QHBoxLayout;
        body->setSpacing(unit / 2);
        body->addWidget(navigation);
        sectionPages->setObjectName("mailSettingsPages");
        sectionPages->setAccessibleName(tr("Settings section contents"));
        body->addWidget(sectionPages, 1);
        outer->addLayout(body, 1);

        auto addPage = [&](Section index) {
            auto scroll = new SettingsPageScroll(unit);
            sectionPages->addWidget(scroll);
            sectionScrolls[index] = scroll;
            return scroll->contentLayout();
        };
        auto group = [&](QVBoxLayout *page, const QString &name) {
            auto box = new QGroupBox(name);
            // Keep native desktop form geometry. Long translated labels and
            // narrow windows wrap rather than forcing a wider top-level window.
            auto form = new QFormLayout(box);
            form->setFieldGrowthPolicy(QFormLayout::FieldsStayAtSizeHint);
            form->setRowWrapPolicy(QFormLayout::WrapLongRows);
            form->setLabelAlignment(Qt::AlignLeft | Qt::AlignVCenter);
            form->setFormAlignment(Qt::AlignLeft | Qt::AlignTop);
            form->setHorizontalSpacing(unit);
            form->setVerticalSpacing(qMax(4, unit / 2));
            page->addWidget(box);
            return form;
        };
        auto general = addPage(General);
        auto form = group(general, tr("Appearance"));
        theme->setObjectName("mailTheme");
        theme->addItems({tr("System"), tr("Light"), tr("Dark")});
        theme->setCurrentIndex(qBound(0, prefs.value("theme", 0).toInt(), 2));
        form->addRow(tr("&Theme"), theme);
        textSize->setObjectName("mailTextSize");
        textSize->setRange(80, 160);
        textSize->setSingleStep(5);
        textSize->setSuffix("%");
        textSize->setKeyboardTracking(false);
        textSize->setValue(prefs.value("textSize", 100).toInt());
        form->addRow(tr("Message text size"), textSize);
        lines->setObjectName("mailMessageLines");
        lines->addItem(tr("2 lines"), 2);
        lines->addItem(tr("3 lines"), 3);
        lines->setCurrentIndex(prefs.value("lines", 2).toInt() == 3 ? 1 : 0);
        form->addRow(tr("Message preview"), lines);
        names->setObjectName("mailCorrespondentNames");
        names->addItems({tr("Email addresses"), tr("Names")});
        names->setCurrentIndex(prefs.value("showCorrespondentNames", true).toBool() ? 1 : 0);
        form->addRow(tr("Show senders as"), names);
        connections = group(general, tr("Connections"));
        backups->setSizePolicy(QSizePolicy::Maximum, QSizePolicy::Fixed);
        backups->setIcon(settingsIcon(Glyph::Backup));
        connections->addRow(backups);
        general->addStretch();

        auto accounts = accountActions = addPage(Accounts);
        form = group(accounts, tr("Account settings"));
        form->setFieldGrowthPolicy(QFormLayout::ExpandingFieldsGrow);
        owners->setObjectName("mailAccounts");
        owners->setSizeAdjustPolicy(QComboBox::AdjustToMinimumContentsLengthWithIcon);
        owners->setMinimumContentsLength(8);
        owners->setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        owners->setMaximumWidth(32 * unit);
        form->addRow(tr("Account"), owners);
        server->setObjectName("mailServerDetails");
        server->setAccessibleName(tr("Account and server"));
        form->addRow(tr("Server"), server);
        nickname->setObjectName("mailAccountLabel");
        nickname->setMaxLength(60);
        nickname->setValidator(new QRegularExpressionValidator(QRegularExpression(R"([^\p{Cc}]{0,60})"),nickname));
        nickname->setClearButtonEnabled(true);
        nickname->setMaximumWidth(32 * unit);
        form->addRow(tr("Account label"), nickname);
        connect(nickname, &QLineEdit::editingFinished, this, &MailSettings::saveLabel);
        form->addRow(tr("Profile picture"),profile);
        profile->updated = [this](const QByteArray &id,bool local) {
            for (int i=0; i<owners->count(); ++i) {
                const auto owner = owners->itemData(i).toJsonObject();
                if (accountId(owner)==id) owners->setItemIcon(i,accountIcon(owner));
            }
            if (onAvatarChanged) onAvatarChanged(id);
            if (local) changed();
        };
        interval->setObjectName("mailRefreshMinutes");
        interval->addItem(tr("Manual"), 0);
        for (int n : {5, 15, 30}) interval->addItem(tr("%1 minutes").arg(n), n);
        interval->addItem(tr("1 hour"), 60);
        for (int hours : {5, 12, 24}) interval->addItem(tr("%1 hours").arg(hours), hours * 60);
        interval->addItem(tr("Custom"), -1);
        customMinutes->setObjectName("mailCustomMinutes");
        customMinutes->setAccessibleName(tr("Custom refresh interval"));
        customMinutes->setRange(1, 1440);
        customMinutes->setSuffix(tr(" min"));
        customMinutes->setKeyboardTracking(false);
        auto timing = new QHBoxLayout;
        timing->addWidget(interval);
        timing->addWidget(customMinutes);
        form->addRow(tr("Auto-refresh"), timing);
        openInbox->setSizePolicy(QSizePolicy::Maximum, QSizePolicy::Fixed);
        form->addRow(openInbox);
        auto folders = group(accounts, tr("Visible folders"));
        folderList->setObjectName("mailVisibleFolders");
        folderList->setAccessibleName(tr("Visible folders"));
        folderList->setFrameShape(QFrame::NoFrame);
        folderList->setSpacing(2);
        folderList->setIconSize(QSize(unit + 4, unit + 4));
        folderList->setMaximumHeight(16 * unit);
        folders->setFieldGrowthPolicy(QFormLayout::ExpandingFieldsGrow);
        folders->addRow(folderList);
        connect(folderList, &QListWidget::itemChanged, this, [this](QListWidgetItem *item) {
            const auto id = item->data(Qt::UserRole).toString();
            if (id.isEmpty()) return;
            const auto key = foldersKey(accountId(selectedOwner()));
            auto hidden = prefs.value(key).toStringList();
            hidden.removeAll(id);
            if (item->checkState() == Qt::Unchecked) hidden.append(id);
            hidden.sort();
            prefs.setValue(key, hidden);
            changed();
        });
        accounts->addStretch();
        connect(owners, &QComboBox::currentIndexChanged, this, &MailSettings::bindOwner);
        connect(interval, &QComboBox::currentIndexChanged, this, [this] {
            const int minutes = interval->currentData().toInt();
            if (minutes < 0) {
                customMinutes->show();
                customMinutes->setFocus();
                customMinutes->selectAll();
            } else {
                bindInterval(minutes);
                saveInterval(minutes);
            }
        });
        connect(customMinutes, &QSpinBox::valueChanged, this, &MailSettings::saveInterval);
        bindOwner();

        auto storagePage = addPage(Storage);
        form = group(storagePage, tr("Mail cache"));
        form->setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
        auto refresh = new QPushButton(settingsIcon(Glyph::Refresh), tr("Refresh"));
        refresh->setObjectName("mailCacheRefresh");
        refresh->setSizePolicy(QSizePolicy::Maximum, QSizePolicy::Fixed);
        connect(refresh, &QPushButton::clicked, this, &MailSettings::refreshStorage);
        form->addRow(refresh);
        form->setAlignment(refresh, Qt::AlignRight);
        storage->setObjectName("mailCacheSize");
        storage->setAccessibleName(tr("Cache size"));
        storage->setAlignment(Qt::AlignCenter);
        storage->setFont(font);
        storage->setSizePolicy(QSizePolicy::Maximum, QSizePolicy::Fixed);
        form->addRow(storage);
        form->setAlignment(storage, Qt::AlignHCenter);
        const QStringList objects{"mailCacheMetadata", "mailCacheOffline", "mailCacheImages"};
        const QStringList labels{tr("Mailbox metadata"), tr("Offline message copies"), tr("Remote image cache")};
        for (size_t i = 0; i < categories.size(); ++i) {
            auto *heading = legend[i] = new QToolButton;
            heading->setObjectName(objects.at(i) + "Heading");
            heading->setText(labels.at(i) + "  ▸");
            heading->setAccessibleName(labels.at(i));
            heading->setToolButtonStyle(Qt::ToolButtonTextBesideIcon);
            heading->setAutoRaise(true);
            heading->setCheckable(true);
            auto *amount = categories[i] = new QLabel;
            amount->setObjectName(objects.at(i));
            amount->setAlignment(Qt::AlignRight | Qt::AlignVCenter);
            form->addRow(heading, amount);
            auto *list = new QListView;
            list->setObjectName(objects.at(i) + "Items");
            list->setAccessibleName(labels.at(i));
            list->setUniformItemSizes(true);
            list->setModel(inventories[i] = new CacheItems(list));
            list->hide();
            form->addRow(list);
            connect(heading, &QToolButton::toggled, list, [heading, list, label = labels.at(i)](bool open) {
                heading->setText(label + (open ? "  ▾" : "  ▸"));
                if (open) {
                    const int rows = qMin(8, list->model()->rowCount());
                    list->setFixedHeight(rows * list->sizeHintForRow(0) + 2 * list->frameWidth());
                }
                list->setVisible(open);
            });
        }
        updateLegend();
        storagePage->addStretch();
        storageStatus(tr("Not calculated"));
        navigation->setCurrentRow(General);
        compactNavigation->setCurrentIndex(General);
        connect(navigation, &QListWidget::currentRowChanged, this, &MailSettings::showSection);
        connect(compactNavigation, &QComboBox::currentIndexChanged, this, &MailSettings::showSection);
        connect(theme, &QComboBox::currentIndexChanged, this, [this](int value) {
            prefs.setValue("theme", value);
            applyTheme();
            changed();
        });
        connect(textSize, &QSpinBox::valueChanged, this, [this](int value) {
            prefs.setValue("textSize", value);
            if (onTextSize) onTextSize(value);
            changed();
        });
        connect(lines, &QComboBox::currentIndexChanged, this, [this] {
            prefs.setValue("lines", messageLines());
            if (onListChange) onListChange(false, true);
            changed();
        });
        connect(names, &QComboBox::currentIndexChanged, this, [this] {
            prefs.setValue("showCorrespondentNames", correspondentNames());
            if (onListChange) onListChange(true, false);
            changed();
        });
        navigationReady = true;
        adaptNavigation();
        applyTheme();
    }

    bool avatars() const { return true; }
    bool correspondentNames() const { return names->currentIndex() == 1; }
    int messageLines() const { return lines->currentData().toInt(); }
    int textPercent() const { return textSize->value(); }
    MailListPresentation::DateMode dateMode() const { return MailListPresentation::DateMode::Contextual; }
    QJsonObject selectedOwner() const { return owners->currentData().toJsonObject(); }
    void setAccounts(const QJsonArray &entries, const QJsonObject &active = {}) {
        const auto selected = active.isEmpty() ? selectedOwner() : active;
        const QSignalBlocker block(owners);
        owners->clear();
        auto add = [&](const QJsonObject &owner, const QJsonArray &folders = {}) {
            if (accountId(owner).isEmpty() || owners->findData(owner) >= 0) return;
            owners->addItem(accountIcon(owner),owner.value("user").toString() + " · " + owner.value("host").toString(), owner);
            owners->setItemData(owners->count() - 1, folders, Qt::UserRole + 1);
            if (owner == selected) owners->setCurrentIndex(owners->count() - 1);
        };
        for (auto entry : entries) add(entry.toObject().value("owner").toObject(), entry.toObject().value("folders").toArray());
        add(active);
        owners->setEnabled(owners->count() > 0);
        bindOwner();
    }
    QStringList accountLabels(const QJsonArray &entries) const {
        QStringList labels;
        QHash<QString, int> counts;
        for (auto entry : entries) {
            const auto owner = entry.toObject().value("owner").toObject();
            const auto label = prefs.value(labelKey(accountId(owner))).toString();
            labels << (label.isEmpty() ? owner.value("user").toString().simplified() : label);
            ++counts[labels.last().toCaseFolded()];
        }
        for (int i = 0; i < labels.size(); ++i) {
            if (counts.value(labels[i].toCaseFolded()) == 1) continue;
            const auto owner = entries.at(i).toObject().value("owner").toObject();
            labels[i] = owner.value("user").toString().simplified() + " · " + owner.value("host").toString();
        }
        return labels;
    }
    int refreshMinutes(const QJsonObject &owner) const {
        return prefs.value(refreshKey(accountId(owner)), 15).toInt();
    }
    bool folderVisible(const QJsonObject &owner, const QJsonObject &folder) const {
        return !prefs.value(foldersKey(accountId(owner))).toStringList().contains(folderId(folder));
    }
    QJsonObject hiddenFolders(const QJsonArray &entries) const {
        QJsonObject values;
        auto append = [&](const QByteArray &id) {
            if (id.size() != 32 || !prefs.contains(foldersKey(id))) return;
            values["folders." + QString::fromLatin1(id.toBase64())] =
                QJsonArray::fromStringList(prefs.value(foldersKey(id)).toStringList());
        };
        if (entries.isEmpty()) {
            // Startup runs before the mailbox roster arrives.
            for (const auto &key : prefs.allKeys())
                if (key.startsWith("folders/")) append(QByteArray::fromHex(key.mid(8).toLatin1()));
        } else {
            for (auto entry : entries) append(accountId(entry.toObject().value("owner").toObject()));
        }
        return values;
    }
    QJsonObject preferences(const QJsonArray &entries) const {
        auto values = entries.isEmpty() ? QJsonObject{} : hiddenFolders(entries);
        if (prefs.contains("theme")) values["theme"] = theme->currentIndex() ? theme->currentIndex() : -1;
        if (prefs.contains("showCorrespondentNames")) values["names"] = correspondentNames();
        if (prefs.contains("lines")) values["lines"] = messageLines();
        if (prefs.contains("pageOrder")) values["pageOrder"] = pageOrder();
        if (prefs.contains("textSize")) values["textSize"] = textPercent();
        for (auto entry : entries) {
            const auto owner = entry.toObject().value("owner").toObject();
            const auto id = accountId(owner);
            if (id.isEmpty()) continue;
            const auto suffix = QString::fromLatin1(id.toBase64());
            if (prefs.contains(refreshKey(id))) values["refresh." + suffix] = refreshMinutes(owner);
            if (prefs.contains(labelKey(id))) values["label." + suffix] = prefs.value(labelKey(id)).toString();
            if (prefs.contains(MailProfile::key(id))) values["avatar." + suffix] = prefs.value(MailProfile::key(id)).toString();
        }
        return values;
    }
    void applyPreferences(const QJsonObject &values, const QJsonArray &entries, const QString &baselineKey = {}) {
        QScopedValueRollback<bool> guard(applying, true);
        const int mode = values.value("theme").toInt();
        if (mode == -1 || mode == 1 || mode == 2) theme->setCurrentIndex(qMax(0, mode));
        if (values.value("names").isBool()) names->setCurrentIndex(values.value("names").toBool() ? 1 : 0);
        setPageOrder(values.value("pageOrder").toInt(-1));
        const int count = values.value("lines").toInt();
        if (count == 2 || count == 3) lines->setCurrentIndex(count - 2);
        const int percent = values.value("textSize").toInt();
        if (percent >= 80 && percent <= 160) textSize->setValue(percent);
        bool relabel = false;
        for (auto entry : entries) {
            const auto id = accountId(entry.toObject().value("owner").toObject());
            if (id.isEmpty()) continue;
            const auto suffix = QString::fromLatin1(id.toBase64());
            const auto avatar = values.value("avatar." + suffix);
            if (avatar.isString()) profile->apply(id,avatar.toString(),baselineKey);
            const auto label = values.value("label." + suffix);
            const auto text = label.toString();
            if (label.isString() && text.size() <= 60 && text.isValidUtf16() &&
                !text.contains(QRegularExpression(R"(\p{Cc})")) && !(id == labelOwner && nickname->isModified()) &&
                (!prefs.contains(labelKey(id)) || prefs.value(labelKey(id)).toString() != text)) {
                prefs.setValue(labelKey(id),text);
                if (id == labelOwner) nickname->setText(text);
                relabel = true;
            }
            const int minutes = values.value("refresh." + suffix).toInt(-1);
            const auto folders = values.value("folders." + suffix);
            if (folders.isArray()) {
                static const QRegularExpression digest("^[a-f0-9]{64}$");
                QStringList hidden;
                for (auto item : folders.toArray())
                    if (digest.match(item.toString()).hasMatch()) hidden.append(item.toString());
                hidden.sort();
                if (hidden.size() == folders.toArray().size() && prefs.value(foldersKey(id)) != QVariant(hidden)) {
                    prefs.setValue(foldersKey(id), hidden);
                    if (accountId(selectedOwner()) == id) bindFolders();
                }
            }
            if (minutes >= 0 && minutes <= 1440 && prefs.value(refreshKey(id), -1).toInt() != minutes) {
                prefs.setValue(refreshKey(id), minutes);
                if (accountId(selectedOwner()) == id) bindInterval(minutes);
            }
        }
        if (relabel && onListChange) onListChange(true,false);
    }

    void openSettings() {
        if (selectedSection == Storage) refreshStorage();
        sectionScrolls[selectedSection]->verticalScrollBar()->setValue(0);
        adaptNavigation();
        back->setFocus();
    }
};
