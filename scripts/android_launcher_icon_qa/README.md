# Normal adaptive launcher-icon qualification

This is fixture-only source; do not add it to any production app or build a new fixture merely to obtain a status. Run during the next coordinated signed Android update/qualification, using the existing owned QA instrumentation package or a minimal authorized disposable fixture. The helper takes no account data, launches no app, and emits only synthetic icon pixels. It must run **from a distinct package**, with manifest package-visibility queries for the exact owned targets being tested. Use existing authorized QA devices and palettes; never change a person's device theme, launcher-wide themed-icon setting, or app selection to force a result.

1. Verify the exact signed APK / package certificate and current installed package/version using the ordinary update receipt. Use `aapt2 dump xmltree --file AndroidManifest.xml <exact-signed.apk>` to obtain numeric resource IDs for application `android:icon` and `android:roundIcon` (and note any overriding launcher-activity icon). Supply zero for round only if the compiled manifest lacks that target; otherwise pass both raw IDs even if identical. A manifest with launcher-activity override must additionally be probed for that actual target.
2. From independent QA instrumentation, call `LauncherIconProbe.inspect(fixtureContext, targetPackage, installedVersionCode, iconId, roundId, sizePx, false)` and again with `true` for round. Run at 48 physical pixels (low-density legibility floor) and the actual launcher icon pixel extent; 48dp times display density is a useful standard bound when launcher layout is not independently known. The probe directly loads PackageManager package resources and passes **null** theme. Its system adaptive mask and overscan bounds come from `AdaptiveIconDrawable`; the original 64x64 grain pixels, charcoal resource value, exact shared background, dynamic framework Material color, and legible untinted/colored cores are asserted. The JSON may be saved by the fixture to its own private test output.
3. Repeat on a second already-owned Material palette at identical mask/density/raster bounds when available, and compare normal and round independently with `python3 compare_receipts.py first.json second.json`. The comparator requires identical foreground alpha, original background and mask pixels; it verifies that the only varying foreground colors interpolate between unchanged white and each reported accent and that ordinary composed icon changes do not escape the selected foreground. Compare different device masks separately instead of claiming pixel parity. Do not change CM's theme to manufacture a second sample.
4. The normal adaptive drawable **is not the launcher system-themed substitute**. Android 16 QPR2+ can synthesize a system theme even if the app omits monochrome artwork. If an already-owned themed launcher surface is part of the normal authorized test, record it independently, including the launcher behavior and any cache delay. Do not modify global settings or add/remove monochrome to force a charcoal plate. If only the normal resource was rendered, report that; do not claim the actual home screen was tested.

Original fixed grain is committed in shared UI; its decoded big-endian ARGB digest is `d9c8b3eb19b9adde78ef4dccd98f9fef8c069bbfc9212760d0af56f77f486d0f`. This receipt complements, not replaces, the existing source/raster/AAPT2 proof that only the chosen paths were modified. No credentials, user home-screen pixels, installed app inventories or account data are needed.

Official behavior: https://developer.android.com/develop/ui/compose/system/icon_design_adaptive

## Tiny reusable fixture, without a second Gradle build

`build_fixture.sh /existing/dedicated/qa-directory` uses the already installed Android 37.0 SDK/build-tools and JDK. It creates an **unsigned**, independent `smallthingz.qa.launchericon` APK with no requested permissions, launcher activity, production signer or user data. Only the four relevant app package names are queried. Sign with the separately authorized owned QA signer and install only in the coordinator-approved owned test user; never use the production signer or silently install in a real profile.

For the exact qualified MyFM 20 package (manifest ID from its binary manifest; no independent round target):

```sh
adb shell am instrument --user "$OWNED_USER" -w -r \
  -e package dev.myfm -e version 20 -e icon 0x7f0c0000 \
  -e round 0 -e isRound false -e size 48 \
  smallthingz.qa.launchericon/smallthingz.qa.icons.IconProbeInstrumentation
```

The probe returns a receipt SHA and filename. Read only its own synthetic `launcher-icon-receipt.json` using the approved fixture transfer/read method (for example debuggable `run-as smallthingz.qa.launchericon --user "$OWNED_USER" cat files/launcher-icon-receipt.json`), and verify the returned digest before storing the receipt. Repeat `isRound true` (manifest fallback) and actual launcher pixel size. A fresh run overwrites only the fixture's own previous receipt, so retain each before the next. Fixture/device lifecycle is separately coordinated.
