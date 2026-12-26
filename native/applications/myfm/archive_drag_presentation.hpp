#pragma once
#include <QString>
#include <QtGlobal>
#include <optional>
#include <utility>

// Only the current preparation owns its status text. The native drag and
// export lease have separate lifetimes and never depend on this receipt.
class ArchiveDragPresentation {
public:
    static QString preparing() { return QStringLiteral("Preparing archive items… keep holding to drag"); }
    quint64 begin(QString previous) {
        if (++serial_ == 0) ++serial_;
        current_ = serial_;
        previous_ = std::move(previous);
        return current_;
    }
    quint64 current() const { return current_; }
    bool owns(quint64 receipt) const { return receipt && receipt == current_; }
    std::optional<QString> end(quint64 receipt, const QString &shown) {
        if (!owns(receipt)) return {};
        current_ = 0;
        auto previous = std::exchange(previous_, QString());
        if (shown == preparing()) return previous;
        return {};
    }
private:
    quint64 serial_ = 0, current_ = 0;
    QString previous_;
};
