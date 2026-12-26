#pragma once
#include <QByteArray>
#include <QJsonArray>
#include <QJsonObject>
#include <QString>
#include <functional>
#include <utility>

// One serial MTP receipt batch. An optional presentation admission is
// checked between native requests, not by cancelling the device session.
class MtpPinPreparation {
public:
    using Admission = std::function<bool()>;
    enum class Next { Revoked, ScopeChanged, Complete, Request };
    explicit MtpPinPreparation(QJsonArray rows = {}, Admission admitted = {})
        : rows_(std::move(rows)), admitted_(std::move(admitted)) {}
    bool live() const { return !admitted_ || admitted_(); }
    Next next(bool scopeMatches) const {
        if (!live()) return Next::Revoked;
        if (!scopeMatches) return Next::ScopeChanged;
        return cursor_ == rows_.size() ? Next::Complete : Next::Request;
    }
    qsizetype cursor() const { return cursor_; }
    QJsonObject current() const { return rows_.at(cursor_).toObject(); }
    // The one pin already sent can finish after gesture revocation. Record
    // its exact receipt first, so it is also released on cancellation.
    bool accept(qsizetype index, const QByteArray &reply) {
        if (index != cursor_ || cursor_ >= rows_.size()) return false;
        bool ok = false;
        const auto number = QString::fromLatin1(reply).trimmed().toULongLong(&ok);
        if (!ok || !number) return false;
        auto row = rows_.at(cursor_).toObject();
        row.insert("ticket", QString::number(number));
        rows_.replace(cursor_, row);
        ++cursor_;
        return true;
    }
    QJsonArray pinned() const {
        QJsonArray result;
        for (qsizetype i = 0; i < cursor_; ++i) result.append(rows_.at(i));
        return result;
    }
    const QJsonArray &rows() const { return rows_; }
private:
    QJsonArray rows_;
    Admission admitted_;
    qsizetype cursor_ = 0;
};
