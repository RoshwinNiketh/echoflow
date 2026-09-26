# Decisions

| Decision | Reason |
| --- | --- |
| One app module with concern-based packages | Minimal architecture with explicit ownership |
| Platform Activity/widgets | Avoid UI frameworks for a bootstrap screen |
| minSdk 26; compile/target 35; JVM bytecode 17 | Explicit baseline and reproducible toolchain |
| AGP 8.9.2, Gradle 8.11.1, Kotlin 2.1.20, serialization 1.8.1 | Pinned compatible versions |
| Serializable sealed AI outcomes | Explicit uncertainty; no prose-as-control protocol |
| AiProvider with a Gemini-only stub adapter | Vendor replacement without domain changes |
| No real AI call or INTERNET permission | No networking required for the first milestone |
| Service shell before recorder/replay | Validate external UI accessibility first |
| No storage or raw screen logging | Decide consent/redaction/retention before capture |
| Snapshot-local IDs and screen-anchor descriptors | Avoid promising persistent node identity |

Toolchain references: [AGP 8.9 compatibility](https://developer.android.com/build/releases/agp-8-9-0-release-notes)
and [serialization releases](https://github.com/Kotlin/kotlinx.serialization/releases).

## Open questions

1. Which physical Samsung/Android device, OS version, third-party app and harmless task?
2. What exact Theme 3 brief and official T1–T14 rubric must be followed?
3. Which node fields remain stable and sufficiently unique on that target?
4. What consent, redaction, storage retention, and AI data-transfer policy is acceptable?
5. After feasibility, which Gemini model/backend and credential provisioning approach?

These questions do not block the bootstrap; they do affect subsequent milestones.
