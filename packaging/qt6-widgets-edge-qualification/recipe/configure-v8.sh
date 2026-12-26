#!/usr/bin/bash
set -euo pipefail
umask 077
export LC_ALL=C.UTF-8
E=/out/evidence; W=/build; I=/input
# No host mounts other than verified read-only input and private output.
# Ordinary isolated container only, no privilege/socket/devices/nested namespaces.
gate(){
 local disk m limit current cpus quota period swap
 disk=$(df -Pk "$W"|awk 'END{print $4}')
 m=$(awk '/^MemAvailable:/{print $2}' /proc/meminfo)
 limit=$(cat /sys/fs/cgroup/memory.max);current=$(cat /sys/fs/cgroup/memory.current)
 cpus=$(nproc);read -r quota period </sys/fs/cgroup/cpu.max;swap=$(cat /sys/fs/cgroup/memory.swap.max)
 [[ "$quota" =~ ^[0-9]+$ && "$period" =~ ^[0-9]+$ && "$period" -gt 0 && "$quota" -eq $((4*period)) && "$swap" == 0 ]]
 [[ "$disk" =~ ^[0-9]+$ && "$m" =~ ^[0-9]+$ && "$current" =~ ^[0-9]+$ && "$cpus" =~ ^[0-9]+$ ]]
 printf 'disk_avail_kib=%s MemAvailableKiB=%s memory_max=%s memory_current=%s cpus=%s quota=%s period=%s swap_max=%s\n' "$disk" "$m" "$limit" "$current" "$cpus" "$quota" "$period" "$swap" >>"$E/gates.log"
 [[ "$disk" -ge 31457280 && "$cpus" -ge 4 ]]
 # Distinct configure-only resource cap; it cannot admit a target compile.
 # The full Widgets build remains held at 16GiB available and 16GiB cap.
 [[ "$limit" =~ ^[0-9]+$ && "$limit" == 8589934592 && "$m" -ge 8388608 ]]
 [[ "$current" -lt "$limit" ]]
}
cgroup_final(){
 # Read actual scope counters, never reset peak or memory events.
 { for f in memory.current memory.peak memory.max memory.swap.max memory.events cpu.max;do printf '%s\n' "$f";cat "/sys/fs/cgroup/$f";done
   df -Pk "$W";awk '/^MemAvailable:/{print}' /proc/meminfo; } >"$E/cgroup-final.log"
}
safe_get(){
 env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy curl --disable --proto '=https' --fail --silent --show-error --connect-timeout 15 --max-time 180 --max-filesize 600000000 "$1" --output "$2"
}
if [[ ${1:-} == bootstrap ]];then
 [[ $(id -u) == 0 && "$BUILD_UID" =~ ^[0-9]+$ && "$BUILD_GID" =~ ^[0-9]+$ && "$BUILD_UID" -ge 1000 && "$BUILD_UID" -le 60000 ]]
 readable_root_logs(){ find "$E" -maxdepth 1 -type f -uid 0 -exec chown "$BUILD_UID:$BUILD_GID" {} +; }
 trap 'rc=$?;trap - EXIT;cgroup_final || rc=1;readable_root_logs || rc=1;exit "$rc"' EXIT
 (cd "$I";sha256sum --strict -c input.sha256)
 mkdir -m700 "$W" "$W/pool" "$W/home" "$W/qt6-base" "$W/runtime"
 mkdir -m700 "$W/qt6-base/src"
 # Exact, narrow input recipe and signed historical package closure from
 # prior independently accepted Qt 6.12.1-2.1 provenance.
 printf '%s  %s\n' 0f882e96573d3fbc0ab3102fefdf013060e13f0f9978439651f6fc3937692c04 "$I/closure319.txt"|sha256sum --strict -c -
 gate
 # Only this throwaway ordinary Arch container's official public keyring.
 # No imported private/user credentials, auto key retrieval or TrustAll.
 pacman-key --init >"$E/keyring-init.log" 2>&1
 pacman-key --populate archlinux >>"$E/keyring-init.log" 2>&1
 cat >"$W/pacman.conf" <<'CONF'
[options]
Architecture = auto
SigLevel = Required DatabaseOptional TrustedOnly
LocalFileSigLevel = Required TrustedOnly
CONF
 [[ $(wc -l <"$I/closure319.txt") == 319 && $(sort -u "$I/closure319.txt"|wc -l) == 319 ]]

 # A prior exact same-image build receipt proves 166 base packages. The
 # accepted historical Qt toolchain has 319 packages, excluding 17 image
 # members. Explicitly transition only this disposable root to that exact
 # closure, using normal dependency checks; never touch the user's system.
 printf '%s  %s\n' d8ab4212ef78c63da26675c482ab484666866468d98b59a01b3fbe662d405415 "$I/base166.txt"|sha256sum --strict -c -
 printf '%s  %s\n' d0f4fceba787c162274a46d53bcc16ae4a7d99b4c410deeedff0f8ebf201595c "$I/exclude17.txt"|sha256sum --strict -c -
 printf 'base-inventory begin\n' >>"$E/bootstrap-transition.log"
 LC_ALL=C pacman --config "$W/pacman.conf" -Q | LC_ALL=C sort >"$E/base-inventory.log"
 cmp "$I/base166.txt" "$E/base-inventory.log"
 [[ $(wc -l <"$I/base166.txt") == 166 && $(wc -l <"$I/exclude17.txt") == 17 ]]
 sed -E 's/-[^-]+-[^-]+-[^-]+$//' "$I/closure319.txt"|LC_ALL=C sort -u >"$E/target-names.log"
 [[ $(wc -l <"$E/target-names.log") == 319 ]]
 cut -d' ' -f1 "$E/base-inventory.log" >"$W/base.names"
 cut -d' ' -f1 "$I/exclude17.txt" >"$W/expected.extras"
 LC_ALL=C comm -23 "$W/base.names" "$E/target-names.log" >"$E/base-extras.log"
 cmp "$W/expected.extras" "$E/base-extras.log"
 LC_ALL=C comm -23 "$I/base166.txt" "$I/exclude17.txt" >"$W/expected.remaining"
 printf '%s  %s\n' b47a101d43340cafa7454ddbc773ea7dd696f91f8a30eddea9fc4b4577451036 "$W/expected.remaining"|sha256sum --strict -c -
 printf 'base-inventory pass; exact 166/17/149\n' >>"$E/bootstrap-transition.log"
 mapfile -t extras <"$W/expected.extras"
 [[ ${#extras[@]} == 17 ]]
 printf 'remove-plan begin\n' >>"$E/bootstrap-transition.log"
 LC_ALL=C pacman --config "$W/pacman.conf" -R --print --print-format '%n %v' -- "${extras[@]}" 2>"$E/remove-plan.stderr"|LC_ALL=C sort >"$E/remove-plan.log"
 cmp "$I/exclude17.txt" "$E/remove-plan.log"
 printf 'remove-plan pass; dependency-checked exact 17\nremove-transaction begin\n' >>"$E/bootstrap-transition.log"
 LC_ALL=C pacman --config "$W/pacman.conf" -R --noconfirm -- "${extras[@]}" >"$E/remove-transaction.log" 2>&1
 LC_ALL=C pacman --config "$W/pacman.conf" -Q | LC_ALL=C sort >"$E/base-remaining.log"
 cmp "$W/expected.remaining" "$E/base-remaining.log"
 printf 'remove-transaction pass; exact 149\nsigned-closure begin\n' >>"$E/bootstrap-transition.log"
 shopt -s nullglob
 printf '%s  %s\n' 5e2d9e447796742af88b121a44ffa70159e780abfa178c51071f4868f96eb11b "$I/closure-signed319.txt"|sha256sum --strict -c -
 [[ $(wc -l <"$I/closure-signed319.txt") == 319 ]]
 awk '{print $2}' "$I/closure-signed319.txt"|sed 's/\.pkg\.tar\.zst$//'|sort >"$W/signed.names"
 cmp "$W/signed.names" "$I/closure319.txt"
 while IFS=' ' read -r repo filename h sig extra;do
  [[ -z "$extra" && "$repo" =~ ^(core|extra)$ && "$filename" =~ ^[A-Za-z0-9_.+@:-]+-(any|x86_64)\.pkg\.tar\.zst$ && "$h" =~ ^[0-9a-f]{64}$ && "$sig" =~ ^[A-Za-z0-9+/=]{1,2048}$ ]]
  row=${filename%.pkg.tar.zst}; name=$(sed -E 's/-[^-]+-[^-]+-[^-]+$//' <<<"$row")
  [[ "$name" =~ ^[A-Za-z0-9_.+@-]+$ && "$row" == "$name-"* ]]
  dest="$W/pool/$filename"
  [[ ! -e "$dest" && ! -L "$dest" ]]
  url="https://archive.archlinux.org/repos/2026/12/12/$repo/os/x86_64/$filename"
  safe_get "$url" "$dest"
  printf '%s  %s\n' "$h" "$dest"|sha256sum --strict -c -
  printf '%s' "$sig"|base64 -d >"$dest.sig"
  # Exact prior signed package bytes plus standard trusted public keyring proof.
  status=$(gpg --homedir /etc/pacman.d/gnupg --no-options --batch --no-auto-key-retrieve --status-fd 1 --verify "$dest.sig" "$dest" 2>/dev/null)
  grep -q '^\[GNUPG:\] GOODSIG ' <<<"$status"
  grep -q '^\[GNUPG:\] VALIDSIG ' <<<"$status"
  grep -Eq '^\[GNUPG:\] TRUST_(FULLY|ULTIMATE) ' <<<"$status"
  ! grep -Eq '^\[GNUPG:\] (BADSIG|ERRSIG|REVKEYSIG|EXPKEYSIG|EXPSIG|KEYREVOKED|KEYEXPIRED)' <<<"$status"
  meta=$(bsdtar -xOf "$dest" .PKGINFO)
  actual_name=$(sed -n 's/^pkgname = //p' <<<"$meta")
  actual_ver=$(sed -n 's/^pkgver = //p' <<<"$meta")
  actual_arch=$(sed -n 's/^arch = //p' <<<"$meta")
  [[ "$actual_name-$actual_ver-$actual_arch" == "$row" ]]
  printf '%s %s\n' "$row" "$h" >>"$E/signed-closure.log"
 done <"$I/closure-signed319.txt"
 packages=("$W/pool/"*.pkg.tar.zst)
 [[ ${#packages[@]} == 319 ]]
 # Reinstall even same-version base members; --needed would allow a different
 # same-version image payload to stand in for the verified archive.
 pacman --config "$W/pacman.conf" -U --noconfirm "${packages[@]}" >"$E/pkg-install.log" 2>&1
 # Installed exact version/arch set, not merely verified package names.
 python3 -I -B - "$I/closure319.txt" <<'PY' >"$E/toolchain-closure.log"
import pathlib as P,sys
expected=set(P.Path(sys.argv[1]).read_text().splitlines());actual=set()
for f in P.Path('/var/lib/pacman/local').glob('*/desc'):
 a=f.read_text().splitlines(); get=lambda k:a[a.index('%'+k+'%')+1]
 actual.add(get('NAME')+'-'+get('VERSION')+'-'+get('ARCH'))
assert len(expected)==319 and actual==expected,(sorted(expected-actual),sorted(actual-expected))
for line in sorted(actual): print(line)
PY
 printf 'signed-closure pass; exact 319\n' >>"$E/bootstrap-transition.log"
 # Bootstrap exits root permanently before fetching/configuring source.
 ! getent passwd "$BUILD_UID" >/dev/null
 if ! getent group "$BUILD_GID" >/dev/null;then groupadd -g "$BUILD_GID" qt-builder;fi
 useradd -M -u "$BUILD_UID" -g "$BUILD_GID" -d "$W/home" -s /usr/bin/bash qt-builder
 chown "$BUILD_UID:$BUILD_GID" "$W" "$W/home" "$W/runtime" "$W/qt6-base" "$W/qt6-base/src" "$E"
 readable_root_logs;trap - EXIT
 exec setpriv --reuid="$BUILD_UID" --regid="$BUILD_GID" --init-groups --no-new-privs \
  env -i PATH=/usr/bin:/bin HOME="$W/home" LC_ALL=C.UTF-8 XDG_RUNTIME_DIR="$W/runtime" \
  BUILD_UID="$BUILD_UID" BUILD_GID="$BUILD_GID" /usr/bin/bash "$I/configure.sh" configure
fi
[[ ${1:-} == configure && $(id -u) == "$BUILD_UID" && $(id -u) -ne 0 && $(awk '/^CapEff:/{print $2}' /proc/self/status) == 0000000000000000 ]]
trap 'rc=$?;trap - EXIT;cgroup_final || rc=1;exit "$rc"' EXIT
ulimit -c 0
cd "$W/qt6-base/src"
gate
# Exact official Qt tag object/peeled commit + source archive checksum from
# the signed Arch source recipe. Public normal HTTPS only; no credentials.
export GIT_TERMINAL_PROMPT=0 GIT_NO_LAZY_FETCH=1
git init -q qtbase
git -C qtbase -c credential.helper= -c http.extraHeader= -c http.followRedirects=false fetch --depth=1 https://github.com/qt/qtbase.git refs/tags/v6.12.1:refs/tags/v6.12.1 >"$E/git-fetch.log" 2>&1
[[ $(git -C qtbase rev-parse refs/tags/v6.12.1) == 7ab0efbe11ba1c3cb6fb28d22742042d71b7c728 && $(git -C qtbase rev-parse 'refs/tags/v6.12.1^{}') == 5af1a37e31a869cd6eb8a73d82e2c71a450e6634 ]]
git -C qtbase checkout -q --detach 5af1a37e31a869cd6eb8a73d82e2c71a450e6634
# makepkg's exact Git archive semantics from the signed Arch recipe chain.
# Only this fresh owned clone's private info/attributes, no source edits.
printf '%s\n' '* -export-subst -export-ignore' >qtbase/.git/info/attributes
git -C qtbase -c core.abbrev=no archive --format=tar refs/tags/v6.12.1 |sha256sum >"$E/official-source.sha256"
grep -Fx '57fc6f9184ada8a5b635f5c7d6bd481dcb302b20fc2f60629f75ef66c9b0e7fc  -' "$E/official-source.sha256"
# Exact accepted official Arch modifiers and prior portal fix, then the new
# single-source Widgets patch. Do not use a partial upstream reconstruction.
patch -d qtbase -p1 <"$I/qt6-base-cflags.patch" >"$E/prepare.log"
patch -d qtbase -p1 <"$I/qt6-base-nostrip.patch" >>"$E/prepare.log"
for f in 11155d6.patch rebased.patch qt6-itemview-native-edge-autoscroll-v2.patch;do
 if [[ "$f" == qt6-itemview-native-edge-autoscroll-v2.patch ]];then
  printf '%s  %s\n' a9e6a5b40867e330a156f39e3aa9339da868b599caaae66caddf6db213b6d00a qtbase/src/widgets/itemviews/qabstractitemview.cpp|sha256sum --strict -c - >>"$E/prepare.log"
 fi
 git -C qtbase apply --check "$I/$f";git -C qtbase apply "$I/$f"
done
printf '%s  %s\n' 34372e8a7f690b754309b8a7e8a7fe600127e658d8f4b54a74804dff85155325 qtbase/src/widgets/itemviews/qabstractitemview.cpp|sha256sum --strict -c - >>"$E/prepare.log"
git -C qtbase diff --binary >"$E/prepared-source.diff"
# Same accepted official devtools makepkg flags and exact CMake configure
# options, including RelWithDebInfo and IPO. No production build command.
export SOURCE_DATE_EPOCH=1797067413 CARCH=x86_64 CMAKE_BUILD_PARALLEL_LEVEL=1
source "$I/dev.conf"
source "$I/PKGBUILD.arch"
srcdir=$PWD
# The official makepkg front end sources its buildenv libraries with nounset
# disabled. These signed libraries intentionally use unset LIBMAKEPKG_*
# include guards and optional shell arrays. Use that exact shell contract only
# while sourcing/invoking prepare_buildenv; errexit/pipefail remain enabled
# and nounset is restored before every subsequent qualification step.
MAKEPKG_LIBRARY=/usr/share/makepkg
printf '%s  %s\n' a623d91655ef807797269c72c2c36881f28b1525fa1bd116862d0763969014d6 "$MAKEPKG_LIBRARY/buildenv.sh"|sha256sum --strict -c -
set +u
source "$MAKEPKG_LIBRARY/buildenv.sh"
prepare_buildenv
set -u
[[ "$SOURCE_DATE_EPOCH" == 1797067413 && "$CARCH" == x86_64 && "$pkgbase" == qt6-base && "$srcdir" == /build/qt6-base/src && "$LTOFLAGS" == -flto=auto ]]
# Check the actual exported C/C++/linker flags before any configure probes.
# The existing CMakeCache comparison remains independently mandatory.
python3 -I -B - "$I/prior-config-flags.txt" "$LTOFLAGS" <<'PYBUILDENV' >"$E/buildenv-flags.log"
import os,pathlib as P,sys
e=dict(l.split('=',1) for l in P.Path(sys.argv[1]).read_text().splitlines())
for k,m in [('CFLAGS','CMAKE_C_FLAGS'),('CXXFLAGS','CMAKE_CXX_FLAGS'),('LDFLAGS','CMAKE_EXE_LINKER_FLAGS')]:
 v=' '.join(os.environ[k].split())
 assert v==e[m],(k,v,e[m])
 print(k+'='+v)
assert sys.argv[2]=='-flto=auto' and os.environ['SOURCE_DATE_EPOCH']=='1797067413'
print('LTOFLAGS='+sys.argv[2])
print('SOURCE_DATE_EPOCH='+os.environ['SOURCE_DATE_EPOCH'])
PYBUILDENV
{ gcc --version; cmake --version; ninja --version; printf 'SOURCE_DATE_EPOCH=%s\n' "$SOURCE_DATE_EPOCH"; printf '%s\n' "$CFLAGS" "$CXXFLAGS" "$LDFLAGS" "$LTOFLAGS"; } >"$E/tools.log"
cmake -B build -S qtbase -G Ninja \
 -DCMAKE_INSTALL_PREFIX=/usr -DCMAKE_BUILD_TYPE=RelWithDebInfo \
 -DINSTALL_BINDIR=lib/qt6/bin -DINSTALL_PUBLICBINDIR=bin -DINSTALL_LIBEXECDIR=lib/qt6 \
 -DINSTALL_DOCDIR=share/doc/qt6 -DINSTALL_ARCHDATADIR=lib/qt6 -DINSTALL_DATADIR=share/qt6 \
 -DINSTALL_INCLUDEDIR=include/qt6 -DINSTALL_MKSPECSDIR=lib/qt6/mkspecs \
 -DINSTALL_EXAMPLESDIR=share/doc/qt6/examples -DFEATURE_journald=ON -DFEATURE_libproxy=ON \
 -DFEATURE_openssl_linked=ON -DFEATURE_system_sqlite=ON -DFEATURE_system_xcb_xinput=ON \
 -DFEATURE_no_direct_extern_access=ON -DFEATURE_mimetype_database=OFF \
 -DCMAKE_INTERPROCEDURAL_OPTIMIZATION=ON -DCMAKE_MESSAGE_LOG_LEVEL=STATUS >"$E/configure.log" 2>&1
grep -Fx 'CMAKE_BUILD_TYPE:STRING=RelWithDebInfo' build/CMakeCache.txt
grep -Fx 'CMAKE_INTERPROCEDURAL_OPTIMIZATION:UNINITIALIZED=ON' build/CMakeCache.txt
cp build/CMakeCache.txt "$E/CMakeCache.txt"
# Verify actual normalized original compiler/linker/configuration options.
python3 -I -B - "$I/prior-config-flags.txt" build/CMakeCache.txt "$I/prior-config-headers.txt" <<'PYFLAGS' >"$E/prior-config-comparison.log"
import pathlib as P,sys,hashlib as H
expected=dict(l.split('=',1) for l in P.Path(sys.argv[1]).read_text().splitlines())
actual={}
for l in P.Path(sys.argv[2]).read_text().splitlines():
 for k in expected:
  if l.startswith(k+':'):actual[k]=' '.join(l.split('=',1)[1].split())
assert actual==expected,(actual,expected)
for k in sorted(actual):print(k+'='+actual[k])
# Configure may not yet materialize syncqt forwarding/install headers. Record
# every real generated config candidate, match or absent; no guessed pass.
for row in P.Path(sys.argv[3]).read_text().splitlines():
 h,path=row.split('  ',1);name=P.PurePosixPath(path).name
 found=[]
 for f in sorted(P.Path('build').rglob(name)):
  if f.is_file() and not f.is_symlink():
   found.append((str(f),H.sha256(f.read_bytes()).hexdigest()))
 print('FEATURE_HEADER',name,'MATCH' if any(d==h for _,d in found) else ('DIFF' if found else 'NOT_PRESENT'),found)
PYFLAGS
ninja -C build -t targets all >"$E/targets.log"
grep -Fx 'Widgets: phony' "$E/targets.log"
ninja -C build -t query Widgets >"$E/target-query.log"
ninja -C build -t graph Widgets >"$E/graph.dot"
ninja -C build -t commands Widgets|LC_ALL=C sort >"$E/commands.canonical"
ninja -C build -n Widgets >"$E/dry-plan.log"
sha256sum "$E/commands.canonical" >"$E/graph.sha256"
# Record the actual generated targeted install rule for independent review.
# No cmake install or candidate extraction is attempted in configure phase.
[[ -f build/src/widgets/cmake_install.cmake && ! -L build/src/widgets/cmake_install.cmake ]]
cp build/src/widgets/cmake_install.cmake "$E/widgets-install.cmake"
{ wc -l "$E/commands.canonical" "$E/dry-plan.log"; du -sk qtbase build "$W/pool"; df -Pk "$W"; free -k; } >"$E/resource-estimate.log"
printf '%s\n' QT_WIDGETS_EXACT_CONFIGURE_GRAPH_ONLY_NO_COMPILE >"$E/qualification.status"
