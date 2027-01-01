// Derived from myted (MIT). See LICENSE-myted.
#pragma once
#include <QPalette>
#include <QColor>
#include <algorithm>
#include <cmath>

// Keep the document itself on the native Base role. Navigation chrome and
// utility panes follow Window with a small hierarchy. Popups reuse chrome;
// a faint frame separates them. No fixed light/dark or theme-specific colors.
namespace smallthingz::ChromePalette {
enum class Region { Side, Chrome };
// DesktopUi selects the process policy before mounting any owned widget.
// Default false preserves all unqualified consumers. Qt widgets/style are
// GUI-thread-owned; no per-frame dynamic property allocation or timer.
inline bool nativeRolePalette=false;
inline QColor nativeSurface(const QPalette &p,QPalette::ColorGroup group,Region region){
    return p.color(group,region==Region::Side?QPalette::AlternateBase:QPalette::Window);
}
inline QColor mix(const QColor &a,const QColor &b,qreal t){
    return QColor::fromRgbF(a.redF()+(b.redF()-a.redF())*t,
                            a.greenF()+(b.greenF()-a.greenF())*t,
                            a.blueF()+(b.blueF()-a.blueF())*t);
}
inline QColor color(const QPalette &p,QPalette::ColorGroup group,Region region){
    if(nativeRolePalette)return nativeSurface(p,group,region);
    const auto base=p.color(group,QPalette::Base),text=p.color(group,QPalette::Text);
    auto chrome=p.color(group,QPalette::Window);
    // Some themes expose identical Base and Window. Preserve a gentle
    // distinction even there by shading toward the theme's own text role.
    const auto distance=[](const QColor &a,const QColor &b){
        return std::max({std::abs(a.redF()-b.redF()),std::abs(a.greenF()-b.greenF()),std::abs(a.blueF()-b.blueF())});
    };
    if(distance(base,chrome)<.035)chrome=mix(base,text,.08);
    if(region==Region::Side)return mix(base,chrome,.5);
    return chrome;
}
inline QColor color(const QPalette &p,Region region){return color(p,p.currentColorGroup(),region);}
inline QPalette palette(const QPalette &source,Region region,bool paintBase=false){
    // Modify only the surface's own background. Native controls, text,
    // selection and line-edit Base continue to use actual system roles.
    auto result=source;
    for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}){
        const auto bg=color(source,group,region);
        result.setColor(group,QPalette::Window,bg);
        if(nativeRolePalette&&region==Region::Side)result.setColor(group,QPalette::WindowText,source.color(group,QPalette::Text));
        if(paintBase)result.setColor(group,QPalette::Base,bg);
    }
    return result;
}
}
