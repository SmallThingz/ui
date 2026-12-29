#pragma once
#include <QtGui>
#include <cmath>

namespace MailReaderColors {
inline double luminance(QColor c) {
    auto linear = [](double x) { return x <= .04045 ? x / 12.92 : std::pow((x + .055) / 1.055, 2.4); };
    return .2126 * linear(c.redF()) + .7152 * linear(c.greenF()) + .0722 * linear(c.blueF());
}

// Nested runs can inherit any surrounding surface. Keep their contrast
// above 4.5:1 even when Qt flattens a wrapper or ignores its background.
inline QColor ink(QColor c, QColor base) {
    const double target = qBound(.70, 4.5 * (luminance(base) + .05) - .05, 1.);
    while (luminance(c) < target)
        c.setRgb((c.red()+256)/2, (c.green()+256)/2, (c.blue()+256)/2);
    return c;
}

inline QColor surface(QColor c, QColor base) {
    if (c.saturation() < 36 || c.lightness() > 225) c = base;
    while (luminance(c) > .115) c = c.darker(135);
    return c;
}

// Only the core's typed style attributes carry colors, always #rrggbb.
// Do this before action/frame registration so a resize cannot restore
// the original paper. Leave URLs, text, image data and tag structure alone.
inline QString adapt(QString html, const QPalette &palette) {
    const auto base = palette.color(QPalette::Base);
    const auto text = ink(palette.color(QPalette::Text), base);
    const auto link = ink(palette.color(QPalette::Link), base);
    auto data = html.data();
    const QStringView source(html);
    bool anchor = false;
    QColor actionPaper;
    for (qsizetype pos = 0; (pos = source.indexOf(u'<', pos)) >= 0;) {
        const auto end = source.indexOf(u'>', pos);
        if (end < 0) break;
        auto tag = source.sliced(pos, end - pos);
        pos = end + 1;
        if (tag.startsWith(u"<a ")) anchor = true;
        if (tag == u"</a") { anchor = false; actionPaper = QColor(); }
        const auto start = tag.indexOf(u" style=\"");
        if (start < 0) continue;
        auto style = tag.sliced(start + 8);
        const auto close = style.indexOf(u'"');
        if (close < 0) continue;
        style = style.first(close);
        for (auto part : style.tokenize(u';')) {
            if (part.size() < 8 || part[part.size()-7] != u'#') continue;
            const auto code = part.last(7);
            auto color = QColor(code.toString());
            if (!color.isValid()) continue;
            if (part.startsWith(u"background-color:")) {
                // Different tinted cells and inline runs otherwise paint stripes.
                // Only a button owns a distinct surface, including its nested label.
                if (tag.startsWith(u"<a ") && style.startsWith(u"display:")) actionPaper = surface(color, base);
                color = actionPaper.isValid() ? actionPaper : base;
            } else if (part.startsWith(u"color:")) {
                if (anchor) color = link;
                else if (color.saturation() < 36) color = text;
                else if (luminance(color) + .05 < 4.5 * (luminance(base) + .05)) color = ink(color, base);
            } else if (part.startsWith(u"border-")) color = palette.color(QPalette::Mid);
            else continue;
            const auto replacement = color.name();
            std::copy_n(replacement.constData(), 7, data + (code.data() - source.data()));
        }
    }
    return html;
}
}
