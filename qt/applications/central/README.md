# Central desktop presentation

A small Qt Widgets view. It has no provider/SDK glue, authentication, network,
account, discovery, storage, file or people features. It does not mutate
anything itself. It mirrors the **public Kotlin** Central presentation:
own-device list/status, compare-code review, explicit unlink warning and one
initial BetterMail sync control. It inherits the application's live Qt palette
and platform controls, with the common slim scrollbar opt-in. The module is
Apache-2.0, matching the shared repository's root license.

Link `SmallThingz::CentralPanel`. Construct a panel with a GUI-thread callback
and bind immutable host snapshots on the GUI thread. It starts unavailable.
The host alone establishes whether the provider and owner are authentic.
Use an opaque non-secret scope and monotonic owner epoch (including provider
replacement and every account/device ownership transition, even A→B→A).
Serials strictly increase across the whole view lifetime. Action revision
increases whenever any mutation capability, roster identity/revision,
review identity/code/deadline, or BetterMail enabled state changes. Status
text/reordering may update without an authority change. An unavailable or
malformed newer snapshot retires that epoch; do not reuse it on reconnection.
One click consumes a revision; publish a new valid revision before another
user action is allowed. Busy, missing capabilities, expired reviews, stale
row versions and disposed views cannot dispatch a mutation intent.

For pairing the host supplies a unique exact review receipt, fresh attempt
ID, verified candidate device ID/revision, plain display name, short comparison
code and a monotonic (at most two-minute) deadline. Do not supply secrets or
log the review. Confirm/cancel carries all receipt identities and the owner
and action revision. Unlink requires the exact currently displayed row and a
separate host review with an exact receipt and expiry; display text explains
that existing copies may remain. Never infer approval from a device ID,
display name, comparison code, or this UI. The host must revalidate the
authenticated owner, capability, actual pending attempt, review identity,
expiry, package policy and backend operation at admission and commit, and
retire stale attempts. Closing/disposal only retires the local view; provider
attempt cleanup, expiry and cancellation are independently host-owned.
Do not restore old pairing review from UI state. Only enable BetterMail
changes after the separately qualified enrollment/data path, and report actual
status rather than optimism. No actual provider integration is included.

Tests: standalone C++ Qt Widgets offscreen synthetic snapshots/callbacks
(normal and scale2). They do not prove a linked-device/provider/real account,
Android host, transfer, signing, UI package or product integration.

## Native account manager

`<smallthingz/central/account.hpp>` supplies `AccountFrame` (native Qt main
window, toolbar, stacked pages and compact operation status) and `AccountRoster`
(native resizable device rows). Unlike the Android-inspired shared semantic
Panel, these desktop surfaces never use procedural grain. Use the shared
DesktopUi theme and PropertiesForm for desktop account settings. The host owns
provider commands, current account/device identity, review and pairing logic.
