# Kizami

**一眼看完所有 AI 訂閱還剩多少。**

[English](README.md)

Kizami 是原生 Android app(Kotlin / Jetpack Compose),讀取你自己 AI 訂閱的用量限額,放在同一張
儀表板上。名字取自「刻み」,量表上的刻度。

> [!WARNING]
> **僅供測試與個人研究,不提供任何保證,風險自行承擔。**
> 登入任何帳號前請先看[免責聲明](#免責聲明)。

## 支援的服務

| 服務 | 拿得到什麼 | 使用的登入 |
|---|---|---|
| **Claude** | 5 小時窗口、週限額、分項、方案等級 | Claude Code 的 OAuth |
| **ChatGPT (Codex)** | 5 小時與週窗口、方案等級、credits 餘額 | Codex CLI 的 OAuth |
| **Grok** | 週限額、重置時刻 | Grok Build 的 OAuth |
| **Antigravity** | 停用中 | Google 條款不允許第三方 app 使用其登入 |

## 功能

- 訂閱月費總覽與扣款日提醒
- 用量歷史圖
- 80% 與 95% 通知
- 四種尺寸的桌面小工具
- 匯出與匯入(絕不包含憑證)

## 刻意不做的事

- **絕不代發任何 prompt。** 只讀用量數字。
- **沒有後端。** 憑證用 Android Keystore 加密後只留在裝置上,不寫進任何 log。
- **不猜數字。** 端點改版或讀不到時會直接說明,不顯示看似合理的錯誤數字。

## 免責聲明

- Kizami 是**非官方**專案,與 Anthropic、OpenAI、xAI、Google 或任何服務商無關,也未獲其背書或贊助。
  各商標屬於其所有人。
- 這些服務商都沒有提供查詢訂閱用量的公開 API。Kizami 用各家官方命令列工具的 OAuth client 登入,
  呼叫該工具所呼叫的用量端點。這些端點沒有公開文件,隨時可能改版或被擋。
- **這樣使用可能違反服務商的服務條款。** 例如 Anthropic 不允許第三方 app 使用其訂閱登入。
  你的帳號可能被限制或停權。
- 本軟體依**「現狀」提供,不附任何明示或默示的保證**。作者不對停權、資料遺失、費用或任何其他
  損害負責。畫面上的數字可能錯誤或過時,重要決定請以服務商官方頁面為準。

## 從原始碼建置

目前沒有發布任何版本。需要 JDK 17 以上與 Android SDK(執行需 Android 8.0 以上;確切的 SDK 版本見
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
