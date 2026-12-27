# MyTerm Qt frontend

MIT; authoritative frontend imported from
ItsMeSamey/myterm f1e755ba6a0060e0804913a6a94e0d3b81a37b8f.
The sole intentional frontend source delta is the live preview readiness
and exact visible paint coverage receipt, which requires the app's
`myterm_preview_generation` nonblocking C ABI. Other transferred frontend
sources and the icon remain byte-identical.
The terminal app owns its Rust core, C ABI headers, build and package policy.

Include this directory's `myterm.pri` from the app's qmake project and add
`qt/include` from the verified shared archive plus the app's ABI include
directory. The app supplies the Rust static library. Terminal glyphs and
ANSI colors remain app-specific Qt rendering; native desktop chrome uses
the shared DesktopUi. Keep the optional `wayland_trim.pro` on its existing
exact Qt private-ABI gate. The app also packages the identical
`myterm.svg` from this directory. Run MyTerm's native tests against the
same pinned shared source closure; no duplicate app-local UI is required.
