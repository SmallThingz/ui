#pragma once
#include "../../../native/applications/myfm/chrome_metrics.hpp"

#include <QApplication>
#include <QWidget>
#include <QStyle>

namespace smallthingz {
// Use the exact shared MyFM chrome recipe from effective logical style/font
// metrics, rather than each app copying fixed pixel sizes or multiplying DPR.
inline ChromeMetrics chromeMetricsFor(const QWidget &sidebar, const QWidget &toolbar) {
    return ChromeMetrics::from(
        sidebar.style()->pixelMetric(QStyle::PM_SmallIconSize, nullptr, &sidebar),
        toolbar.style()->pixelMetric(QStyle::PM_ToolBarIconSize, nullptr, &toolbar),
        sidebar.fontMetrics().height(), toolbar.fontMetrics().height());
}
inline ChromeMetrics chromeMetricsFor(const QWidget &widget) {
    return chromeMetricsFor(widget, widget);
}

// Compact logical rhythm: no decorative density multiplier or physical DPR.
// Keep the existing MyFM toolbar/sidebar hit rectangles independent.
struct CompactLayoutMetrics {
    int unit, iconGap, rowGap, sectionGap, contentInset, formGap, fieldPadding;
    static constexpr CompactLayoutMetrics fromFontHeight(int font) {
        const int unit=std::max(1,(std::max(1,font)+2)/4);
        return {unit,std::min(4,std::max(2,(unit+1)/2)),std::min(6,unit),
                std::min(12,2*unit),std::min(12,2*unit),std::min(6,unit),std::min(5,unit)};
    }
};
inline CompactLayoutMetrics compactLayoutMetricsFor(const QWidget &widget) {
    return CompactLayoutMetrics::fromFontHeight(widget.fontMetrics().height());
}

// A one-line item should not reserve a blank second line. Fit both actual
// normal and bold text heights and the full native icon without clipping.
struct SummaryMetrics {
    int padding, icon, gap, height, lineGap, titleHeight, detailHeight;
    static constexpr SummaryMetrics from(int small,int normal,int title,bool twoLines,bool hasIcon) {
        normal=std::max(1,normal);title=std::max(1,title);small=std::max(1,small);
        const int font=std::max(normal,title);
        const auto d=CompactLayoutMetrics::fromFontHeight(font);
        const int pad=std::min(10,std::max(4,d.unit+2));
        const int icon=std::max(std::max(18,font+3),small);
        const int lines=twoLines?std::min(3,d.iconGap):0;
        const int block=title+(twoLines?lines+normal:0);
        const int content=std::max(block,hasIcon?icon:0);
        return {pad,icon,d.rowGap,std::max(twoLines?36:24,content+2*d.fieldPadding),lines,title,normal};
    }
};
inline SummaryMetrics summaryMetricsFor(const QWidget *widget,const QFont &font,bool twoLines,bool hasIcon) {
    const auto *style=widget?widget->style():QApplication::style();
    auto bold=font;bold.setBold(true);
    return SummaryMetrics::from(style->pixelMetric(QStyle::PM_SmallIconSize,nullptr,widget),
        QFontMetrics(font,widget).height(),QFontMetrics(bold,widget).height(),twoLines,hasIcon);
}
} // namespace smallthingz
