// Derived from MyTerm and MyTed (MIT). See LICENSE-myted.
#pragma once
#include "surface_color.hpp"
#include <QApplication>
#include <QToolTip>
#include <functional>

namespace smallthingz {
// Optional app-owned surface choice, independent of QStyle identity (Qt's
// stylesheet style can wrap any application style). The resolver is pure:
// compute valid colors from the effective palette, never capture a style,
// widget, or another short-lived object. The controller owns application.
struct TooltipPaletteColors { QColor base,text,edge; };
using TooltipPaletteProvider = std::function<TooltipPaletteColors(const QPalette&,QPalette::ColorGroup)>;
namespace detail {
struct TooltipSurface {
    virtual QColor tooltipColor(const QPalette &, QPalette::ColorGroup) const = 0;
protected:
    ~TooltipSurface() = default;
};
}

// QToolTip uses its own inactive palette; some native themes leave its
// fallback pale-yellow colors untouched even when the desktop is dark.
inline void refreshTooltipPalette(const QPalette &native,const TooltipPaletteProvider& provider={}){
    if(provider){
        // Custom surfaces use the native palette as the base so Qt's tooltip
        // label and panel primitive agree even underneath a QSS wrapper.
        auto next=native;
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
            const auto colors=provider(native,group);
            next.setColor(group,QPalette::Window,colors.base);
            next.setColor(group,QPalette::ToolTipBase,colors.base);
            next.setColor(group,QPalette::WindowText,colors.text);
            next.setColor(group,QPalette::ToolTipText,colors.text);
            next.setColor(group,QPalette::Mid,colors.edge);
        }
        if(next!=QToolTip::palette())QToolTip::setPalette(next);
        return;
    }
    // Legacy/default consumers retain their existing role behavior.
    const auto *style = dynamic_cast<const detail::TooltipSurface *>(QApplication::style());
    auto next=QToolTip::palette();
    for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
        auto palette = native;
        palette.setCurrentColorGroup(group);
        const auto color = style ? style->tooltipColor(native, group)
                                 : detail::surfaceColor(palette, Surface::Chrome).toRgb();
        next.setColor(group,QPalette::ToolTipBase,color);
        next.setColor(group,QPalette::ToolTipText,native.color(group,QPalette::WindowText));
    }
    if(next!=QToolTip::palette())QToolTip::setPalette(next);
}
}
