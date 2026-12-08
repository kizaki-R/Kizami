# Gauge release rules
#
# 原則:只保留 R8 靠靜態分析看不到的東西(反射、codegen 產物、manifest 以外的入口)。
# 每一條都寫清楚為什麼,不要放無差別的 -keep class **。

# ── kotlinx.serialization ──────────────────────────────────────────────────
# 序列化器是編譯期產生的 companion,R8 看不出它被用到。少了就會在執行期
# SerializationException,而且只有在使用者匯入備份或讀 pricing-seed 時才炸。
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class ** {
    @kotlinx.serialization.Serializable <fields>;
}

# ── Room ───────────────────────────────────────────────────────────────────
# 產生的 _Impl 類是靠名字反射載入的。
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# ── WorkManager ────────────────────────────────────────────────────────────
# Worker 由框架依類名實體化,不是我們 new 出來的。
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# ── Glance ─────────────────────────────────────────────────────────────────
# widget 上的 ↻ 走 actionRunCallback<T>(),T 是反射載入的。
-keep class * implements androidx.glance.appwidget.action.ActionCallback { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidget { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { *; }

# ── OkHttp ─────────────────────────────────────────────────────────────────
# OkHttp 自帶 consumer rules,這裡只補掉可選依賴的警告。
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ── Tink(security-crypto 的底層)────────────────────────────────────────
# Tink 的 class 檔引用了 ErrorProne 的註解,但那些註解是 compile-only、
# 不會進 runtime classpath。純粹是缺註解,不影響行為。
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# ── 專案自己的模型 ─────────────────────────────────────────────────────────
# enum 的 valueOf() 在讀 Room 欄位與偏好設定時是靠字串反查的。
-keepclassmembers enum com.kizakiworks.kizami.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
