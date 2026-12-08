package com.kizakiworks.kizami.connector.gemini

/**
 * 在 gemini.google.com 裡走到「用量限制」頁,並把那幾張卡的文字帶回來。
 *
 * **為什麼要走訪**:用量不在首頁,而是藏在兩層前端路由後面
 * (漢堡選單 → 齒輪 → 用量限制)。頁面長這樣:
 *
 * ```
 * 用量限制  PRO
 * 目前用量 ⓘ            已使用 9%
 * 重設時間:上午3:57
 * 每週上限               已使用 1%
 * 重設時間:8月11日 下午3:57
 * ```
 *
 * 這也是 `WebLoginPhase.WALKING` 當初被設計出來的原因:走訪要靠連續多次輪詢才走得完,
 * 每一輪點一下、回報「還在路上」,下一輪才繼續。一次跑完是做不到的——
 * Angular 換頁需要時間,而且我們不該在同一個 tick 裡連點。
 *
 * **點擊的邊界**:只點自己頁面上的導覽元素(選單、設定、用量),
 * 絕不送出任何表單、不碰輸入框、不觸發任何生成請求。這條線是這支 app 的底線。
 *
 * 純字串,所以組出來的東西壞了在 JVM 就抓得到。
 */
internal object GeminiProbe {

    /** 一張卡的文字上限。整頁 innerText 會把診斷行擠爆,而卡片本身很短。 */
    private const val MAX_CARD_LEN = 220

    /** 最多帶回幾張卡。實際只有兩張(目前用量 / 每週上限),留點餘裕。 */
    private const val MAX_CARDS = 6

    /** 可點的導覽元素文字上限——真正的按鈕文字都很短,太長的是內容不是按鈕。 */
    private const val MAX_LABEL_LEN = 24

    /**
     * @return 一段 JS,執行後回傳 JSON 字串:
     * `{"url":…,"signedIn":bool,"plan":…,"cards":[…],"walked":…,"seen":[…]}`
     *
     * - `cards` 有東西 → 已經站在用量頁上,可以解析
     * - `walked` 有值 → 這一輪點了某個東西,還在路上(對應 WALKING)
     * - 兩個都空 → 走不下去,`seen` 是頁面上看得到的導覽選項,當診斷用
     *
     * 腳本自己 catch 所有例外——丟出去的話 `evaluate` 只會拿到 null,線索全沒。
     */
    fun scanScript(): String =
        """
        (function () {
          try {
            var out = {};
            out.url = location.href;
            out.signedIn = location.pathname.indexOf('signin') < 0 &&
                           location.hostname.indexOf('accounts.google') < 0;

            function textOf(el) {
              return ((el && (el.innerText || el.textContent)) || '').replace(/\s+/g, ' ').trim();
            }

            // --- 1) 已經在用量頁?找「已使用 N%」那幾張卡 ---
            // 取最小的容器:祖先節點也會含這段文字,不篩的話會拿到整頁
            var cards = [];
            var pct = /(\d+(?:\.\d+)?)\s*%/;
            var usedWord = /已使用|使用情況|used/i;
            var all = document.querySelectorAll('div,section,li');
            for (var i = 0; i < all.length && cards.length < $MAX_CARDS; i++) {
              var t = textOf(all[i]);
              if (!t || t.length > $MAX_CARD_LEN) continue;
              if (!pct.test(t) || !usedWord.test(t)) continue;
              // 已經被某張卡包含的就不重複收
              var dup = false;
              for (var c = 0; c < cards.length; c++) {
                if (cards[c].indexOf(t) >= 0 || t.indexOf(cards[c]) >= 0) { dup = true; break; }
              }
              if (!dup) cards.push(t);
            }
            out.cards = cards;

            // 方案等級:用量頁標題旁邊那個小標籤(PRO / ULTRA / FREE)
            out.plan = '';
            try {
              var heads = document.querySelectorAll('h1,h2,[role="heading"]');
              for (var h = 0; h < heads.length; h++) {
                var ht = textOf(heads[h]);
                var m = ht.match(/\b(PRO|ULTRA|FREE|ADVANCED)\b/i);
                if (m) { out.plan = m[1].toUpperCase(); break; }
              }
            } catch (ignored0) {}

            if (cards.length) { out.walked = ''; out.seen = []; return JSON.stringify(out); }

            // --- 2) 還沒到,往用量頁走一步 ---
            // 只點導覽用的元素,絕不碰輸入框或送出類的按鈕
            function clickByText(re) {
              var sel = 'a,button,[role="button"],[role="menuitem"],[role="tab"],[aria-label]';
              var nodes = document.querySelectorAll(sel);
              for (var n = 0; n < nodes.length; n++) {
                var el = nodes[n];
                var label = textOf(el) || el.getAttribute('aria-label') || '';
                label = label.trim();
                if (!label || label.length > $MAX_LABEL_LEN) continue;
                if (!re.test(label)) continue;
                if (el.offsetParent === null && el.getClientRects().length === 0) continue;
                try { el.click(); return label; } catch (ignored1) {}
              }
              return '';
            }

            // 由近而遠:先找目標本身,找不到才往上一層入口退
            var walked =
              clickByText(/用量限制|用量與限制|Usage limits?|使用量限制/i) ||
              clickByText(/^設定|Settings|說明與設定|Settings & help/i) ||
              clickByText(/主選單|Main menu|Open menu|展開選單/i);
            out.walked = walked;

            // 走不動時把看得到的導覽選項帶回去當診斷
            var seen = [];
            try {
              var cand = document.querySelectorAll('a,button,[role="button"],[role="menuitem"]');
              for (var s = 0; s < cand.length && seen.length < 14; s++) {
                var st = textOf(cand[s]);
                if (st && st.length <= $MAX_LABEL_LEN && seen.indexOf(st) < 0) seen.push(st);
              }
            } catch (ignored2) {}
            out.seen = seen;

            return JSON.stringify(out);
          } catch (e) {
            return JSON.stringify({ error: String(e) });
          }
        })()
        """.trimIndent()
}
