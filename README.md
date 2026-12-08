# Kizami

**See how much is left on your AI subscriptions, in one glance.**

[繁體中文](README.zh-TW.md)

Kizami is a native Android app (Kotlin / Jetpack Compose) that reads the usage limits of your own
AI subscriptions and puts them on one dashboard. The name comes from 刻み, the tick marks on a gauge.

> [!WARNING]
> **For testing and personal research only. No warranty. Use at your own risk.**
> See the [disclaimer](#disclaimer) before you sign in with any account.

## Providers

| Provider | What you get | Sign-in used |
|---|---|---|
| **Claude** | 5-hour window, weekly limits, per-category breakdown, plan | Claude Code OAuth |
| **ChatGPT (Codex)** | 5-hour and weekly windows, plan, credit balance | Codex CLI OAuth |
| **Grok** | Weekly limit and reset time | Grok Build OAuth |
| **Antigravity** | Disabled | Google's terms do not allow third-party apps to use its sign-in |

## Features

- Monthly subscription cost overview with billing-day reminders
- Usage history charts
- Notifications at 80% and 95%
- Home screen widgets in four sizes
- Export and import (credentials are never included)

## What it deliberately does not do

- **It never sends a prompt for you.** It only reads usage numbers.
- **It has no backend.** Credentials are encrypted with Android Keystore, stay on the device and are
  never logged.
- **It does not guess.** If an endpoint changes or cannot be read, the app says so instead of showing
  a plausible but wrong number.

## Disclaimer

- Kizami is **unofficial**. It is not affiliated with, endorsed by or sponsored by Anthropic, OpenAI,
  xAI, Google or any other provider. All trademarks belong to their owners.
- None of these providers offers a public API for subscription usage. Kizami signs in with the OAuth
  client of each provider's own command-line tool and calls the usage endpoint that tool calls. These
  endpoints are undocumented and can change or be blocked at any time.
- **Doing this may violate a provider's terms of service.** Anthropic, for example, does not allow
  third-party apps to use its subscription sign-in. Your account could be restricted or suspended.
- The software is provided **"as is", without warranties or conditions of any kind**. The authors are
  not liable for account suspension, data loss, charges or any other damage. The figures shown may be
  wrong or out of date; check the provider's own page before relying on them.

## Build from source

There are no published releases. You need JDK 17 or newer and the Android SDK (Android 8.0 or newer to
run; check `gradle/libs.versions.toml` for the exact SDK levels).

```bash
./gradlew test ktlintCheck detekt      # unit tests and static checks
./gradlew :app:assembleRelease         # app/build/outputs/apk/release/
```

Release signing is read from the environment variables `KIZAMI_KEYSTORE_PATH`,
`KIZAMI_KEYSTORE_PASSWORD`, `KIZAMI_KEY_ALIAS` and `KIZAMI_KEY_PASSWORD`. Without them the output is
`app-release-unsigned.apk`; use `./gradlew :app:assembleDebug` for an installable test build.

## License

[Apache License 2.0](LICENSE). Third-party components are listed in [NOTICE](NOTICE).
