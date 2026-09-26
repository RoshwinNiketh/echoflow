# Physical-device accessibility evaluation

The project owner supplied initial snapshot samples for YouTube, Chrome, Zomato and
Amazon; see PROJECT_STATUS.md for the exact observations and missing context. They do
not prove selector stability, recording fidelity or Samsung T1–T14. Continue evaluating
several candidate apps offering harmless browsing/search,
rather than assuming Amazon/Zomato offer the best accessibility. Never enter payment
credentials, OTPs, passwords or other sensitive data for this protocol.

## Exact procedure

1. On the development machine build with `gradlew.bat :app:assembleDebug
   :app:testDebugUnitTest :app:lintDebug`. Connect the physical phone with USB debugging,
   authorize that computer, and run `adb devices` to confirm the intended device.
2. Install: `adb -s DEVICE_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk`.
3. Open EchoFlow and tap **Open accessibility settings**. Enable **EchoFlow** under
   installed/downloaded accessibility apps.
4. If Android 13+ blocks sideloaded accessibility access, open system Settings → Apps →
   EchoFlow → app info overflow menu → **Allow restricted settings**, then return to
   accessibility settings and enable EchoFlow. The option/location can vary by device.
   Only enable this for your trusted build. See
   [Android restricted-settings guidance](https://support.google.com/android/answer/12623953?hl=en).
5. Return to EchoFlow. Verify service enabled is true and session is IDLE.
6. Enter one exact installed target package (case-sensitive, no wildcards/spaces).
   Obtain it from the app's trusted store listing or `adb shell pm list packages`.
   No QUERY_ALL_PACKAGES permission or in-app package discovery is used.
7. Tap **Start observation session**. Verify ACTIVE and the correct package.
8. Switch to the target app. Navigate one harmless multi-screen browsing/search flow.
   Pause briefly on each screen (automatic captures are throttled to 300 ms). Return
   to EchoFlow after each screen you want to measure: only the latest capture is kept.
9. Inspect result, snapshot ID/time, visited/normalized/pruned counts, duration, depth,
   resource ID/text/description/actionable counts, incomplete reasons, anchor counts,
   and candidate signature fingerprint. Record metrics in a separate evaluation sheet,
   never raw text/tree dumps. Returning to EchoFlow publishes PACKAGE_MISMATCH without
   capturing EchoFlow contents; prior complete metrics are explicitly historical.
10. While ACTIVE, switch to an unrelated app, then return. Verify PACKAGE_MISMATCH and
    current=false. Historical target metrics must not be interpreted as a fresh capture.
    Return to the target and trigger a screen change; verify a new target snapshot can
    be captured (it becomes historical again when returning to EchoFlow).
11. Repeat the same navigation at least five times, sampling the same screens and
    recording each capture's ID/time/trigger. Compare candidate fingerprints, counts,
    truncation and latency. Do not infer selector stability from counts alone.
12. Force-stop only the target app using its Android app info → Force stop (or
    `adb -s DEVICE_SERIAL shell am force-stop EXACT_TARGET_PACKAGE`).
    Relaunch it and repeat the same navigation and measurements.
13. Tap **Stop observation and clear snapshots**. Confirm IDLE and no stored snapshot.
14. Visit the target and an unrelated app again; return and verify IDLE, no new result
    and no retained snapshot. Optionally disable the accessibility service afterward.
15. Repeat with another candidate third-party app using a newly started session.
    Record device/app versions and limitations separately. A negative finding is valid.

If no snapshots arrive, verify service enabled, session ACTIVE, exact package and a
fresh supported event. ROOT_UNAVAILABLE / WINDOW_UNAVAILABLE / PACKAGE_MISMATCH /
ERROR are observations, not successful coverage. Do not log raw trees to diagnose.
A no-result state can mean no eligible event or a throttled event, not an empty UI.

## Per-app/per-screen measurement template

Copy this blank table for each screen and repetition; do not fill results without
measurement. Record app name, package, app version, device/model, Android version,
date, commit and configured SnapshotLimits first.

| Field | Measured observation |
| --- | --- |
| App name / package / version | Not measured |
| Device / Android version / date / commit | Not measured |
| Screen/task / repetition / after relaunch? | Not measured |
| Snapshot ID / epoch time / trigger / status | Not measured |
| Raw visited nodes / normalized nodes / pruned nodes | Not measured |
| Nodes with resource IDs | Not measured |
| Visible text / content-description counts; useful-label coverage | Not measured |
| Actionable / editable nodes | Not measured |
| Traversal/capture latency ms / maximum depth | Not measured |
| Truncation reasons / null-root incidents | Not measured |
| Signature IDs/labels counts / candidate fingerprint | Not measured |
| Stability across repetitions | Not measured |
| Stability after app relaunch | Not measured |
| Custom view / WebView / Compose limitations | Not measured |
| Conclusion / evidence / next action | Not measured |

The diagnostics screen provides counts and a digest, not node samples or proof of
semantic usefulness. F2/F3 semantic coverage/selector evaluation may require a later
explicitly approved, locally minimized inspection view; do not mark them passed from
counts alone. F7 fingerprints are candidate evidence only, particularly for partial
trees, window-class changes, ads and dynamic labels. No raw-tree export is implemented.
