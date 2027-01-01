// SPDX-License-Identifier: MIT
#pragma once
#include "surface_palette.hpp"
#include <QApplication>
#include <QPushButton>
#include <QWidget>
#include <functional>
#include <utility>

namespace smallthingz {

// QGuiApplication emits the effective palette, rather than the previous
// widget's resolved roles. The widget owns the subscription. No timer,
// app-specific theme reader, or captured initial palette is needed.
inline void bindEffectivePalette(QWidget &owner, std::function<void(const QPalette &)> apply) {
    QObject::connect(qApp,&QGuiApplication::paletteChanged,&owner,apply);
    apply(qApp->palette());
}

// Preserve inheritance of every role not intentionally remapped.
inline QPalette paletteRoleOverrides(const QPalette &effective) {
    QPalette roles=effective;
    roles.setResolveMask(0);
    return roles;
}

inline void bindBaseWindow(QWidget &owner) {
    bindEffectivePalette(owner,[&owner](const QPalette &effective) {
        auto roles=paletteRoleOverrides(effective);
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled})
            roles.setColor(group,QPalette::Window,effective.color(group,QPalette::Base));
        owner.setPalette(roles);
    });
}

// SharpStyle legacy primary actions intentionally consume WindowText/Base;
// its native role mode already consumes Highlight/HighlightedText. Only an
// explicitly destructive action needs an override in the latter policy.
inline void bindPrimaryAction(QPushButton &owner, bool destructive=false) {
    owner.setProperty("smallthingzPrimary",true);
    if(ChromePalette::nativeRolePalette && !destructive) return;
    bindEffectivePalette(owner,[&owner,destructive](const QPalette &effective) {
        auto roles=paletteRoleOverrides(effective);
        const auto background=ChromePalette::nativeRolePalette?QPalette::Highlight:QPalette::WindowText;
        const auto foreground=ChromePalette::nativeRolePalette?QPalette::HighlightedText:QPalette::Base;
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}) {
            if(group==QPalette::Disabled) {
                roles.setColor(group,background,effective.color(group,background));
                roles.setColor(group,foreground,effective.color(group,foreground));
            } else {
                roles.setColor(group,background,destructive?QColor("#b32635"):effective.color(group,QPalette::Highlight).darker(125));
                roles.setColor(group,foreground,destructive?QColor(Qt::white):effective.color(group,QPalette::HighlightedText));
            }
        }
        owner.setPalette(roles);
    });
}
} // namespace smallthingz
