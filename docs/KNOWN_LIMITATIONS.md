# Known limitations

- AccessibilityService is a lifecycle shell; enabling it does not inspect or record UI.
- No physical-device evidence exists. Accessibility coverage and node stability vary
  with app rendering, updates, localization, dynamic content, and Android/OEM behavior.
- All T1–T14 remain NOT TESTED. Build success cannot establish runtime feasibility.
- Serialization checks shape only. Semantic validation, redaction, safety gates,
  persistence/migrations, and snapshot freshness checks remain future work.
- GeminiAiProvider is a typed non-networking stub. No real synthesis, matching, fallback,
  model configuration, or API-key path exists. LocalModelProvider is not implemented.
- No recorder, replay, speech, cross-app automation, background capture, or gesture
  injection is implemented. Package-wide event subscription must be narrowed before
  the next inspector captures data.
- No official Theme 3 brief or T1–T14 definitions were provided; scope and test mapping
  need reconciliation if an external rubric differs from these provisional tests.
- SDK 35 targeting is a prototype build choice; distribution requirements are outside
  this bootstrap. This project does not claim store readiness or accessibility-tool status.
