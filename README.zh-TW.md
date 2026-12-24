<p align="center">
  <img src="./assets/banner-zh-TW.png" alt="Kizami 橫幅" width="100%" />
</p>

https://github.com/user-attachments/assets/211213f1-f46c-4f29-ad1b-b19436ef2a2e

<p align="center"><a href="https://www.youtube.com/watch?v=a8hQEq987aA">在 YouTube 看 1080p 版</a></p>

[![CI](https://github.com/kizaki-R/Kizami/actions/workflows/ci.yml/badge.svg)](https://github.com/kizaki-R/Kizami/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84.svg)](#從原始碼建置)

# Kizami

[English](README.md) | 繁體中文

**一眼看完所有 AI 訂閱還剩多少。**

Kizami 是原生 Android app(Kotlin / Jetpack Compose),讀取你自己 AI 訂閱的用量限額,放在同一張
儀表板上。名字取自「刻み」,量表上的刻度。

> [!WARNING]
> **僅供測試與個人研究,不提供任何保證,風險自行承擔。**
> 登入任何帳號前請先看[免責聲明](#免責聲明)。

## 截圖

<p align="center">
  <img src="./assets/screenshots-zh-TW.png" alt="儀表板、詳情、費用與設定畫面" width="100%" />
</p>

1. **儀表板**:最上方同心圓,每個服務一張正方形卡片,每個窗口各佔一列
2. **詳情**:用量歷史與每個窗口的精確重置時刻
3. **費用**:你實際的每月支出,價格由你自己設定
4. **設定**:語言、同步、同心圓畫哪個窗口、提醒

## 支援的服務

| 服務 | 拿得到什麼 | 使用的登入 |
|---|---|---|
| **Claude** | 5 小時窗口、週限額、分項、方案等級 | Claude Code 的 OAuth |
| **ChatGPT (Codex)** | 5 小時與週窗口、方案等級、credits 餘額 | Codex CLI 的 OAuth |
| **Grok** | 週限額、重置時刻 | Grok Build 的 OAuth |
| **OpenCode Go** | 5 小時、每週、每月限額與重置時刻 | 你貼上的 API key(有官方文件的端點,沒有 OAuth) |
| **Antigravity** | 停用中 | Google 條款不允許第三方 app 使用其登入 |

## 功能

- 每個服務一張正方形卡片:每個窗口(5 小時、每週、每月)各佔一列,有自己的百分比、進度條與重置倒數;
  精確的重置時刻在詳情頁
- 最上方的同心圓可選擇畫 5 小時、每週,或兩者中離上限較近的那個
- 主數字可切換「已用」或「剩餘」
- 自動同步可選 5、15、30、60 分鐘,也可以整個關掉(5 分鐘需要開啟背景常駐)
- 訂閱月費總覽與扣款日提醒;每個訂閱預設 $20,實際金額由你自己改
- 用量歷史圖
- 80% 與 95% 通知
- 桌面小工具:單一方案的 2×2;可拉伸的圓環版(一列畫 5 小時單環,兩列在內圈加上每週);
  兩列的清單版(5 小時與每週並排)
- 偵測背景同步需要的權限;榮耀、小米、OPPO、vivo 另外引導到手機自己的自動啟動設定
- 匯出與匯入(絕不包含憑證)

## 使用說明

<p align="center">
  <img src="./assets/guide-zh-TW.png" alt="四步開始使用" width="100%" />
</p>

第一次開啟 app 時會有四頁導覽,講的就是下面這些步驟。第一頁右上角可以切換語言;之後在
**設定 → 語言** 改,想再看一次導覽就到 **設定 → 重看導覽**。

1. **選你的服務。** *設定 → Provider*:打開你有訂閱的家。清單的順序就是卡片的順序,排第一的顏色會變成背景光。
2. **登入。** Claude、ChatGPT、Grok 會打開瀏覽器:登入並授權後回到 Kizami。OpenCode Go 沒有登入流程;到 OpenCode 主控台的 *Account → Personal API keys → Add API key*,權限選 **Read only**(或 **Restricted** 並把 *Usage* 設成 *Read*),把 key 貼進 Kizami。
3. **看卡片。** 大數字是主窗口(5 小時;Grok 是週限額)。下面每一列是一個窗口:它的百分比、進度條與重置倒數。點卡片看歷史圖與精確重置時刻。
4. **設定價格與提醒。** *費用* 頁每個訂閱預設每月 $20,改成你實際付的金額。通知在 80% 與 95% 提醒你。

小提醒:
- **看已用還是剩餘?** *設定 → 顯示邏輯* 可以把大數字在「已用」與「剩餘」之間切換。
- **同心圓。** *設定 → 同心圓顯示* 可選 5 小時、每週,或兩者中離上限較近的那個。
- **同步。** 每 5、15、30、60 分鐘,或整個關掉。5 分鐘需要開啟背景常駐,因為系統自己的排程最快也只能 15 分鐘一次。
- **桌面小工具。** 長按主畫面 → *小工具* → 找 Kizami。每次同步後會重繪。
- **部分手機的背景同步。** 廠商的省電管理可能把它停掉。榮耀請到 *啟動管理* 關掉自動管理,
  並打開三個手動開關。
- **OpenCode Go 的 5 小時窗口顯示「—」?** 那個窗口要等你第一次使用額度才開始計時,所以還沒有倒數可以顯示。

## 刻意不做的事

- **絕不代發任何 prompt。** 只讀用量數字。
- **沒有後端。** 憑證用 Android Keystore 加密後只留在裝置上,不寫進任何 log。
- **不猜數字。** 端點改版或讀不到時會直接說明,不顯示看似合理的錯誤數字。

## 免責聲明

- Kizami 是**非官方**專案,與 Anthropic、OpenAI、xAI、Google 或任何服務商無關,也未獲其背書或贊助。
  各商標屬於其所有人。
- Claude、ChatGPT、Grok 都沒有提供查詢訂閱用量的公開 API。Kizami 用各家官方命令列工具的 OAuth client 登入,
  呼叫該工具所呼叫的用量端點。這些端點沒有公開文件,隨時可能改版或被擋。
- OpenCode Go 有公開文件的用量端點,但只能用 API key。key 預設也能呼叫模型,請建立「唯讀」或「受限」的 key;Kizami 只拿它來讀你的用量。
- **這樣使用可能違反服務商的服務條款。** 例如 Anthropic 不允許第三方 app 使用其訂閱登入。
  你的帳號可能被限制或停權。
- 本軟體依**「現狀」提供,不附任何明示或默示的保證**。作者不對停權、資料遺失、費用或任何其他
  損害負責。畫面上的數字可能錯誤或過時,重要決定請以服務商官方頁面為準。

## 從原始碼建置

簽章版 APK 在 [Releases 頁面](https://github.com/kizaki-R/Kizami/releases)。要自己建置需要 JDK 17 以上與 Android SDK(執行需 Android 8.0 以上;確切的 SDK 版本見
`gradle/libs.versions.toml`)。

```bash
./gradlew test ktlintCheck detekt      # 單元測試與靜態檢查
./gradlew :app:assembleRelease         # app/build/outputs/apk/release/
```

正式簽章從環境變數 `KIZAMI_KEYSTORE_PATH`、`KIZAMI_KEYSTORE_PASSWORD`、`KIZAMI_KEY_ALIAS`、
`KIZAMI_KEY_PASSWORD` 讀取。沒有設定時輸出 `app-release-unsigned.apk`;要可安裝的測試版請用
`./gradlew :app:assembleDebug`。

## 授權

[Apache License 2.0](LICENSE)。第三方元件列於 [NOTICE](NOTICE)。
