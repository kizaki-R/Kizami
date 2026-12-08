# Kizami

**一眼看完所有 AI 訂閱還剩多少。**

名字取自「刻み」—— 量表上的刻度;`時を刻む` 也扣到那些重置倒數。

原生 Android(Kotlin / Compose)。
`applicationId` = `com.kizakiworks.kizami`。

---

## 它做什麼

各家 AI 訂閱,一張儀表板:

| Provider | 拿得到什麼 | 怎麼拿 |
|---|---|---|
| **Claude** | 5 小時窗口、週限額、分項、方案等級 | Claude Code 的 OAuth |
| **ChatGPT (Codex)** | 5 小時 / 週窗口、方案等級、credits 餘額 | Codex CLI 的 OAuth |
| **Grok** | 週限額、重置時刻 | Grok Build 的 OAuth |
| **Antigravity** | 目前停用 | Google 條款不允許第三方 app 使用其登入 |

加上:訂閱月費總覽與扣款日提醒、用量歷史圖、80/95% 通知、四種尺寸的 widget、
匯出/匯入(**憑證絕不包含**)。

## 它刻意不做什麼

- **絕不代發任何 prompt。** 只讀用量數字。
- **沒有後端。** 憑證用 Android Keystore 加密後只留在這台裝置,不上傳、不寫進任何 log。
- **不猜數字。** 端點改版或讀不到時,它會直說「這條管道可能已失效」,
  而不是顯示一個看起來合理的錯誤數字。

## 誠實的部分

這四家**沒有一家提供官方的用量查詢 API**。所有數字都來自各家網頁自己在用的內部路由,
用的是你自己的登入。所以:

- 對方隨時可以改掉或擋掉,那時該家會停止更新並顯示失效標記
- 這踩在各家服務條款的灰色地帶(Anthropic 2026-02 政策、xAI AUP),
  連接頁對每一家都有明確的風險揭露,是否使用請自行判斷

## 開發

```bash
./gradlew ktlintFormat                 # 先格式化
./gradlew test ktlintCheck detekt      # 296 個單元測試 + 靜態檢查
./gradlew :app:assembleRelease         # → app/build/outputs/apk/release/app-release.apk
```

APK 約 3.1 MB(已 minify)。

正式簽章從環境變數讀取:`KIZAMI_KEYSTORE_PATH`、`KIZAMI_KEYSTORE_PASSWORD`、`KIZAMI_KEY_ALIAS`、
`KIZAMI_KEY_PASSWORD`。沒有設定時輸出 `app-release-unsigned.apk`。
