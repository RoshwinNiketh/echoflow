# Demo script

## Bootstrap demo (available after installation; not yet device-tested)

1. Build with `./gradlew :app:assembleDebug` and install the debug APK on a consenting
   physical device using `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
2. Launch EchoFlow. Show the bootstrap notice and next-milestone description.
3. Open accessibility settings; explain screen-content access and manually enable
   EchoFlow only for evaluation. The current service does not capture or act.
4. Show Flow/Slot/Step, AiProvider, and the explicit JSON outcome schemas in source.
5. Disable the service. State that recording, AI, and replay are not implemented.

## Next milestone demo (planned, not currently available)

Add a bounded, explicitly started node inspector. Select and document one third-party
app and device. Navigate a harmless task five times and after relaunch. Compare node
IDs, labels, descriptions and capabilities, showing gaps as well as stable selectors.
Present redacted evidence and measured coverage/stability; update test statuses only
for cases actually executed. Do not claim an end-to-end automation demo yet.
