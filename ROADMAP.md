# Depot roadmap

This is the authoritative implementation roadmap for the Depot ecosystem.
Milestones are ordered; a milestone is not complete until its exit criteria pass
and a human maintainer marks it complete.

Status legend: planned · in-progress · blocked · done (never mark done without verification)

## Milestone 0 — Engineering foundation — in progress
- Inspect environment, initialize repositories, documentation, governance, CI.

## Milestone 1 — Specifications — planned
- DPK archive requirements; manifest semantics; repository authoring requirements.
- Repository trust research (TUF-like vs alternatives); dependency semantics.
- Specification fixtures; record unresolved decisions in `depot-spec`.

## Milestone 2 — Rust backend (libdepot) — in progress (skeleton)
- Public interfaces; metadata models; manifest parse/validate.
- Safe archive inspection with resource limits; structured errors; tests.

## Milestone 3 — CLI and SDK — planned
- `depot package inspect|validate|build`, `depot repo init|validate|build|sign|serve`, `depot doctor`.
- Repository metadata generation; deterministic package creation.
- Human-reviewed CLI conventions.

## Milestone 4 — Repository trust and hardening — planned
- Approved signing/verification; malformed-input and fuzz testing; reproducibility checks.

## Milestone 5 — F-Droid compatibility — planned
- Read F-Droid repositories preserving their trust model; interoperability fixtures.

## Milestone 6 — Android integration — deferred
JNI, Kotlin frontend, Compose UI, PackageInstaller integration, emulator/device testing, human UI review.

## Milestone 7 — Extended ecosystem — deferred
Environment adapters (Shizuku, Sui, etc.), Anna integration, broader package support.

## Explicit non-goals for now
Anna implementation, root acquisition, instrumentation, network transport design.
