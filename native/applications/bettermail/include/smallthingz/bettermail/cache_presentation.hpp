#pragma once
#include <QtCore>
#include <array>
#include <limits>

namespace MailCachePresentation {
enum Category : size_t { Metadata, OfflineMessages, RemoteImages, Other, Count };
using Totals = std::array<qint64, Count>;

inline bool cacheHash(QStringView value) {
    if (value.size() != 16) return false;
    for (const QChar c : value)
        if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')))
            return false;
    return true;
}

// Rust's remote-image writer names a direct leaf as lowercase SHA-256
// plus .img. A nested file, temporary file or unrelated cache entry is
// not attributed to remote images merely because of its parent directory.
inline bool imageCacheLeaf(QStringView leaf) {
    if (leaf.size() != 68 || !leaf.endsWith(u".img")) return false;
    for (const QChar c : leaf.first(64))
        if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
    return true;
}

// Only classify formats the real desktop cache writer owns. Offline MIME
// bodies contain their attachments; do not invent a second attachment total.
inline Category category(QStringView relative) {
    if (relative.startsWith(u"images/"))
        return imageCacheLeaf(relative.sliced(7)) ? RemoteImages : Other;
    const QStringView prefix(u"bettermail-v1/");
    if (!relative.startsWith(prefix)) return Other;
    const auto rest = relative.sliced(prefix.size());
    if (rest == u"latest") return Metadata;
    const auto slash = rest.indexOf('/');
    if (slash != 16 || !cacheHash(rest.first(slash))) return Other;
    const auto leaf = rest.sliced(slash + 1);
    if (leaf == u"page" || (leaf.startsWith('p') && cacheHash(leaf.sliced(1)))) return Metadata;
    if (cacheHash(leaf)) return OfflineMessages;
    return Other;
}

inline qint64 addBytes(qint64 base, qint64 size) {
    size = qMax<qint64>(0, size);
    return size > std::numeric_limits<qint64>::max() - base
        ? std::numeric_limits<qint64>::max() : base + size;
}

inline qint64 total(const Totals &totals) {
    qint64 sum = 0;
    for (const auto size : totals) sum = addBytes(sum, size);
    return sum;
}
}
