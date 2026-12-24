<p align="center">
  <img src="./assets/banner-en.png" alt="Kizami banner" width="100%" />
</p>

https://github.com/user-attachments/assets/211213f1-f46c-4f29-ad1b-b19436ef2a2e

<p align="center">On-screen text is in Chinese. <a href="https://www.youtube.com/watch?v=a8hQEq987aA">Watch in 1080p with English subtitles on YouTube</a>.</p>

[![CI](https://github.com/kizaki-R/Kizami/actions/workflows/ci.yml/badge.svg)](https://github.com/kizaki-R/Kizami/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84.svg)](#build-from-source)

# Kizami

English | [繁體中文](README.zh-TW.md)

**See how much is left on your AI subscriptions, in one glance.**

Kizami is a native Android app (Kotlin / Jetpack Compose) that reads the usage limits of your own
AI subscriptions and puts them on one dashboard. The name comes from 刻み, the tick marks on a gauge.

> [!WARNING]
> **For testing and personal research only. No warranty. Use at your own risk.**
> See the [disclaimer](#disclaimer) before you sign in with any account.

## Screenshots

<p align="center">
  <img src="./assets/screenshots-en.png" alt="Dashboard, detail, cost and settings screens" width="100%" />
</p>

1. **Dashboard**: rings on top, one square card per service with every window on its own row
2. **Detail**: usage history and the exact reset time of each window
3. **Cost**: your real monthly spend, with prices you set
4. **Settings**: language, sync, which window the rings draw, alerts

## Providers

| Provider | What you get | Sign-in used |
|---|---|---|
| **Claude** | 5-hour window, weekly limits, per-category breakdown, plan | Claude Code OAuth |
| **ChatGPT (Codex)** | 5-hour and weekly windows, plan, credit balance | Codex CLI OAuth |
| **Grok** | Weekly limit and reset time | Grok Build OAuth |
| **OpenCode Go** | 5-hour, weekly and monthly limits with reset times | API key you paste (documented endpoint, no OAuth) |
| **Antigravity** | Disabled | Google's terms do not allow third-party apps to use its sign-in |

## Features

- One square card per service: every window (5-hour, weekly, monthly) on its own row with its percent,
  a bar and the time left until it resets; exact reset times on the detail page
- Concentric rings on top; choose whether they draw the 5-hour window, the weekly window or whichever is
  closer to its limit
- Show usage as used or as remaining
- Auto sync every 5, 15, 30 or 60 minutes, or switch it off (5 minutes needs the background monitor)
- Monthly subscription cost overview with billing-day reminders; every plan starts at $20 and you set the
  real price yourself
- Usage history charts
- Notifications at 80% and 95%
- Home screen widgets: a 2×2 tile for one plan; a resizable rings widget (one row shows the 5-hour ring,
  two rows add the weekly ring inside); and a two-row list with 5-hour and weekly side by side
- Checks the permissions background sync needs, and points Honor, Xiaomi, OPPO and vivo users to
  their phone's own auto-start settings
- Export and import (credentials are never included)

## How to use

<p align="center">
  <img src="./assets/guide-en.png" alt="Four steps to your first reading" width="100%" />
</p>

The first time you open the app, a four-page tour explains the same steps. The language switch is on its
first page; you can change it later in **Settings → Language**, and replay the tour from **Settings → Replay the intro**.

1. **Pick your services.** *Settings → Provider*: turn on the ones you subscribe to. The order on that list is the order of the cards, and the first one's color becomes the background light.
2. **Sign in.** Claude, ChatGPT and Grok open your browser: sign in and authorize, then come back to Kizami. OpenCode Go has no sign-in flow; in the OpenCode console open *Account → Personal API keys → Add API key*, choose **Read only** (or **Restricted** with *Usage* set to *Read*), and paste the key into Kizami.
3. **Read the cards.** The big number is the main window (5 hours, or weekly for Grok). Each row below it is one window: its percent, a bar and the time until it resets. Tap a card for the history chart and the exact reset times.
4. **Set prices and alerts.** *Cost* starts every plan at $20 a month: change it to what you actually pay. Alerts fire at 80% and 95%.

Good to know:
- **Used or left?** *Settings → Display logic* flips the big number between what you used and what remains.
- **Rings.** *Settings → Ring shows* picks the 5-hour window, the weekly window, or whichever is closer to its limit.
- **Sync.** Every 5, 15, 30 or 60 minutes, or off. Five minutes needs the background monitor, because the system's own scheduler cannot run more often than every 15 minutes.
- **Widgets.** Long-press the home screen, open *Widgets* and look for Kizami. They redraw after every sync.
- **Background sync on some phones.** Vendor battery managers can stop it. On Honor, turn off
  automatic management under *App launch* and enable all three manual switches.
- **OpenCode Go shows "—" for the 5-hour window?** That window only starts when you first use your allowance, so there is nothing to count down yet.

## What it deliberately does not do

- **It never sends a prompt for you.** It only reads usage numbers.
- **It has no backend.** Credentials are encrypted with Android Keystore, stay on the device and are
  never logged.
- **It does not guess.** If an endpoint changes or cannot be read, the app says so instead of showing
  a plausible but wrong number.

## Disclaimer

- Kizami is **unofficial**. It is not affiliated with, endorsed by or sponsored by Anthropic, OpenAI,
  xAI, Google or any other provider. All trademarks belong to their owners.
- Claude, ChatGPT and Grok offer no public API for subscription usage. Kizami signs in with the OAuth
  client of each provider's own command-line tool and calls the usage endpoint that tool calls. These
  endpoints are undocumented and can change or be blocked at any time.
- OpenCode Go documents a usage endpoint, but only for API keys. A key can also call models unless you
  create it as read-only or restricted, so create one of those; Kizami only uses it to read your meters.
- **Doing this may violate a provider's terms of service.** Anthropic, for example, does not allow
  third-party apps to use its subscription sign-in. Your account could be restricted or suspended.
- The software is provided **"as is", without warranties or conditions of any kind**. The authors are
  not liable for account suspension, data loss, charges or any other damage. The figures shown may be
  wrong or out of date; check the provider's own page before relying on them.

## Build from source

Signed APKs are on the [releases page](https://github.com/kizaki-R/Kizami/releases). To build it yourself you need JDK 17 or newer and the Android SDK (Android 8.0 or newer to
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
