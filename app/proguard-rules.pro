# InvestLife Release R8 / ProGuard 規則

# 保留除錯堆疊來源檔名與行號，並保留泛型與註解供 Room / Serialization / Hilt 使用
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# kotlinx.serialization（JSON 備份與 TWSE/TPEx API DTO）
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class tw.com.investlife.**$$serializer { *; }
-keepclassmembers class tw.com.investlife.** {
    *** Companion;
}
-keepclasseswithmembers class tw.com.investlife.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-keepclassmembers class * implements kotlinx.serialization.internal.GeneratedSerializer {
    *;
}

# 保留專案網路 DTO、備份 DTO、安全導覽路由與序列化／Room 儲存用 Enum 名稱
-keep class tw.com.investlife.data.backup.** { *; }
-keep class tw.com.investlife.data.input.** { *; }
-keep class tw.com.investlife.data.remote.** { *; }
-keep class tw.com.investlife.ui.navigation.** { *; }
-keepclassmembers enum tw.com.investlife.domain.model.** { *; }
-keepclassmembers enum tw.com.investlife.domain.analytics.** { *; }
-keepclassmembers enum tw.com.investlife.domain.input.** { *; }
-keepclassmembers enum tw.com.investlife.domain.ai.** { *; }
-keep class tw.com.investlife.domain.ai.** { *; }
-keep class tw.com.investlife.data.ai.** { *; }
-keep class tw.com.investlife.domain.ocr.** { *; }
-keep class tw.com.investlife.data.ocr.** { *; }
-keep class com.google.ai.edge.litertlm.** { *; }

# ML Kit 以反射建立 ComponentRegistrar；AGP 9 起 -keep class 不再連帶保留無參數建構子
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# Ktor Client（OkHttp Engine）與 ServiceLoader 實作
-keep class io.ktor.** { *; }
-keep class * implements io.ktor.client.HttpClientEngineContainer { *; }
-keep class * implements io.ktor.client.plugins.HttpClientPlugin { *; }
-dontwarn org.slf4j.**
-dontwarn java.lang.instrument.**
-dontwarn java.lang.management.**
-dontwarn sun.misc.**
-dontwarn kotlinx.coroutines.debug.**
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
