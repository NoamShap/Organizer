# Orgnaizer

Daily planner that reads your calendar, email, tasks and notes (read-only, on-device,
rule-based) and builds a plan for today.

- `shared/` Kotlin Multiplatform: planner, rules, Google connectors (Ktor), Compose UI.
- `androidApp/` Android app: Google sign-in, encrypted storage, app lock, read aloud, morning sync.
- `desktopApp/` Windows / Mac / Linux preview (in-app notes only for now).
- iPhone: shared code compiles; app shell in `shared/src/iosMain` (needs Xcode and an Apple developer account).

Setup for Google access: [docs/GOOGLE_SETUP.md](docs/GOOGLE_SETUP.md).
Builds: every push to `main` or `v1` publishes a GitHub release with the APK and Windows installer.
