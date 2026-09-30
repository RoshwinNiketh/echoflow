# Storage

FlowRepository persists validated Flow v3 and at most 20 finished RunLog v2 records in
an Android private AtomicFile with a strict version-1 envelope. No snapshots, raw teaching
evidence, gestures, screenshots, continuations or credentials enter this repository.
Unsupported or malformed data is rejected, never automatically migrated/overwritten.
