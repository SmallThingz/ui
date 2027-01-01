#!/usr/bin/bash
# Machine-readable flags for native palette owners using direct compiler
# drivers. Single GNU make query; no shell eval, no duplicated KF6 paths.
set -euo pipefail
root=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)
if [[ $(uname -s) != Linux ]]; then
    printf 'CXXFLAGS=\nLIBS=\n'
    exit 0
fi
test -f "$root/native_theme.mk"
exec make --no-print-directory -s -f "$root/native_theme.mk" -f - smallthingz-native-theme-flags <<'MAKE'
.PHONY: smallthingz-native-theme-flags
smallthingz-native-theme-flags:
	$(info CXXFLAGS=$(SMALLTHINGZ_NATIVE_THEME_CXXFLAGS))
	$(info LIBS=$(SMALLTHINGZ_NATIVE_THEME_LIBS))
	@:
MAKE
