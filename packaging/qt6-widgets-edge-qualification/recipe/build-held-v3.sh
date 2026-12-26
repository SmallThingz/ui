#!/usr/bin/bash
# INERT until the configure-only run's exact graph and install rule have
# been independently reviewed and a distinct build workflow pins them.
# This source is never called by the configure-only template.
set -euo pipefail
umask 077
export LC_ALL=C.UTF-8 SOURCE_DATE_EPOCH=1797067413
E=/out/evidence
[[ $(id -u) -ne 0 && $(awk '/^CapEff:/{print $2}' /proc/self/status) == 0000000000000000 ]]
[[ ${APPROVED_WIDGETS_GRAPH_SHA256:-} =~ ^[0-9a-f]{64}$ && ${APPROVED_WIDGETS_INSTALL_SHA256:-} =~ ^[0-9a-f]{64}$ ]]
# Caller must pass literal independently reviewed digests via immutable
# definition, not workflow user input or a self-generated approval.
cd /build/qt6-base/src
[[ $(git -C qtbase rev-parse HEAD) == 5af1a37e31a869cd6eb8a73d82e2c71a450e6634 ]]
printf '%s  %s\n' 34372e8a7f690b754309b8a7e8a7fe600127e658d8f4b54a74804dff85155325 qtbase/src/widgets/itemviews/qabstractitemview.cpp|sha256sum --strict -c -
printf '%s  %s\n' "$APPROVED_WIDGETS_INSTALL_SHA256" build/src/widgets/cmake_install.cmake|sha256sum --strict -c -
ninja -C build -t commands Widgets|LC_ALL=C sort >"$E/commands.build.canonical"
printf '%s  %s\n' "$APPROVED_WIDGETS_GRAPH_SHA256" "$E/commands.build.canonical"|sha256sum --strict -c -
disk=$(df -Pk /build|awk 'END{print $4}');m=$(awk '/^MemAvailable:/{print $2}' /proc/meminfo)
limit=$(cat /sys/fs/cgroup/memory.max);cpus=$(nproc)
[[ "$disk" =~ ^[0-9]+$ && "$m" =~ ^[0-9]+$ && "$limit" =~ ^[0-9]+$ && "$cpus" =~ ^[0-9]+$ ]]
[[ "$disk" -ge 31457280 && "$m" -ge 16777216 && "$limit" -ge 17179869184 && "$cpus" -ge 4 ]]
grep -Fx 'CMAKE_BUILD_TYPE:STRING=RelWithDebInfo' build/CMakeCache.txt
grep -Fx 'CMAKE_INTERPROCEDURAL_OPTIMIZATION:UNINITIALIZED=ON' build/CMakeCache.txt
# No graph edits, dependency interposition, partial manual linking or flag
# relaxation. Cold prerequisite Core/Gui/moc work is admitted if the actual
# reviewed Ninja graph requires it. A fresh worker cannot claim reuse.
cmake --build build --target Widgets --parallel 2 >"$E/widgets-build.log" 2>&1
lib=build/lib/libQt6Widgets.so.6.12.1
[[ -f "$lib" && ! -L "$lib" && $(stat -c %h "$lib") == 1 && -O "$lib" ]]
# Preserve the exact completed -- unstripped, not installed -- target
# immediately, before any later qualification can fail. This cap and the
# separate build artifact collector must be reviewed after Q, before B runs.
bytes=$(stat -c %s "$lib")
[[ "$bytes" =~ ^[0-9]+$ && "$bytes" -gt 0 && "$bytes" -le 536870912 ]]
candidate="$E/retained-libQt6Widgets.so.6.12.1"
[[ ! -e "$candidate" && ! -L "$candidate" ]]
install -m600 "$lib" "$candidate";cmp "$lib" "$candidate"
sha256sum "$lib" "$candidate" >"$E/widgets-built.sha256"
readelf -W -h -d -n -V "$candidate" >"$E/widgets-built.abi"
# Install/strip phase deliberately held pending actual graph/install-rule
# peer. Use only generated official CMake targeted install semantics and
# Arch's exact packaging/strip policy, never patchelf or direct overwrite.
printf '%s\n' WIDGETS_TARGET_BUILT_ONLY_NOT_PACKAGED_NOT_QUALIFIED >"$E/widgets-build.status"
