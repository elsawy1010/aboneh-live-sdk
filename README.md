# aboneh-live-sdk

Live camera from a driver's phone to parents inside the Aboneh app (WebRTC). Android, Kotlin.

| Folder | What |
|---|---|
| `sdk/` | Android SDK `aboneh-live` + `sample` app. Build with Gradle 8.7, JDK 17, Android SDK 34: `:aboneh-live:assembleRelease`, `:sample:assembleDebug`. |
| `dist/` | Prebuilt `aboneh-live-0.1.0.aar`. |
| `docs/` | `INTEGRATION_AR.md` / `INTEGRATION_AR.pdf` (Arabic integration guide) and `API.md` / `API.pdf`. |
| `examples/` | Backend examples (Node, PHP) and Android driver/parent screens. |

Your server calls the live service with a secret API key and hands short-lived tokens to the app. The key never goes inside the app. Service address and key are provided by the service owner; the sample uses the placeholder `https://live.example.com`.

No secrets are in this repository.
