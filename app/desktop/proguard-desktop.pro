-keep class org.jetbrains.skia.** { *; }
-keep class org.jetbrains.skiko.** { *; }

-assumenosideeffects public class androidx.compose.runtime.ComposerKt {
    void sourceInformation(androidx.compose.runtime.Composer,java.lang.String);
    void sourceInformationMarkerStart(androidx.compose.runtime.Composer,int,java.lang.String);
    void sourceInformationMarkerEnd(androidx.compose.runtime.Composer);
    boolean isTraceInProgress();
    void traceEventStart(int, java.lang.String);
    void traceEventEnd();
}

# Kotlinx Coroutines Rules
# https://github.com/Kotlin/kotlinx.coroutines/blob/master/kotlinx-coroutines-core/jvm/resources/META-INF/proguard/coroutines.pro

-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-keepclassmembers class kotlin.coroutines.SafeContinuation {
    volatile <fields>;
}
-dontwarn java.lang.instrument.ClassFileTransformer
-dontwarn sun.misc.SignalHandler
-dontwarn java.lang.instrument.Instrumentation
-dontwarn sun.misc.Signal
-dontwarn java.lang.ClassValue
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement

# https://github.com/Kotlin/kotlinx.coroutines/issues/2046
-dontwarn android.annotation.SuppressLint

# https://github.com/JetBrains/compose-jb/issues/2393
-dontnote kotlin.coroutines.jvm.internal.**
-dontnote kotlin.internal.**
-dontnote kotlin.jvm.internal.**
-dontnote kotlin.reflect.**
-dontnote kotlinx.coroutines.debug.internal.**
-dontnote kotlinx.coroutines.internal.**
-keep class kotlin.coroutines.Continuation
-keep class kotlinx.coroutines.CancellableContinuation
-keep class kotlinx.coroutines.channels.Channel
-keep class kotlinx.coroutines.CoroutineDispatcher
-keep class kotlinx.coroutines.CoroutineScope
# this is a weird one, but breaks build on some combinations of OS and JDK (reproduced on Windows 10 + Corretto 16)
-dontwarn org.graalvm.compiler.core.aarch64.AArch64NodeMatchRules_MatchStatementSet*

-dontnote com.sun.javafx.**

-keep class io.ktor.serialization.** { *; }
-keep class org.slf4j.** { *; }
-keep class org.slf4j2.** { *; }
-keep class * implements com.github.panpf.sketch.util.ComponentProvider { *; }
-keep class org.apache.logging.log4j.** { *; } # class org.apache.logging.log4j.spi.StandardLevel not an enum

-keep class kotlinx.coroutines.** { *; }
-keep class sun.misc.Unsafe { *; }
-keep class androidx.datastore.** { *; }

-keep class com.sun.jna.** { *; } # native binding
-keep class ** implements com.sun.jna.Callback { *; } # JNA callbacks are invoked via native reflection; ProGuard optimization must not remove or inline them

-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; } # JNI binds native methods by name; shrink/optimize must not remove or alter them
-keep class org.openani.mediamp.mpv.** { *; } # libmediampv calls back into Java via FindClass/GetMethodID by name
# libmediampv (mediamp-mpv/src/cpp/method_cache.cpp) also resolves this interface from
# the mediamp-api `io` package via FindClass and invokes read([BII)I / seekTo(J)V /
# close()V through GetMethodID — outside the mpv.** rule above. Keeping the interface
# members also pins the override names in implementing classes.
-keep class org.openani.mediamp.io.SeekableInput { *; }

-keep class ** extends me.him188.ani.datasources.api.subject.SubjectProvider { *; }
-keep class ** extends me.him188.ani.datasources.api.source.MediaSource { *; }
-keep class ** extends me.him188.ani.datasources.api.source.MediaSourceFactory { *; }
-keep class ** extends io.ktor.client.HttpClientEngineContainer { *; }

# Service loaders

-keep class me.him188.ani.datasources.** { *; } # has service config
-keep class org.apache.logging.slf4j.SLF4JServiceProvider { *; }
-keep class ** extends org.slf4j.spi.SLF4JServiceProvider { *; }
-keep class org.freedesktop.dbus.** { *; } # dbus-java uses ServiceLoader and extensive reflection

# Ktor related

-keep class me.him188.ani.danmaku.ani.client.AniDanmakuSenderImpl { *; } # Caused by: kotlinx.serialization.json.internal.JsonDecodingException: Expected class kotlinx.serialization.json.JsonObject as the serialized body of kotlinx.serialization.Polymorphic<List>, but had class kotlinx.serialization.json.JsonArray

-keep class io.ktor.** { *; } 
-keep class kotlin.reflect.jvm.internal.** { *; } 


# Access to compileOnly dependencies
-dontwarn aQute.bnd.**
-dontwarn okhttp3.internal.**
-dontwarn org.apache.logging.log4j.**	
-dontwarn reactor.blockhound.**
-dontwarn com.ctc.wstx.**
-dontwarn com.lmax.disruptor.**
-dontwarn com.sun.jna.internal.**
-dontwarn **

-dontnote ** # the configuration keeps the entry point...

-keep class me.him188.ani.app.data.persistent.database.AniDatabase_Impl # ClassNotFoundError
-keep class androidx.compose.runtime.SnapshotStateKt__DerivedStateKt { *; } # VerifyError
-keep class okio.Okio__JvmOkioKt { *; } # VerifyError
-keep class okio.Okio__OkioKt { *; } # VerifyError
-keep class okio.** # VerifyError
-keep class kotlinx.serialization.json.** { *; } # SerializationException: Serializer for class 'JsonLiteral' is not found.

-keep class kotlin.Metadata { *; }
# ProGuard 不解析也不改写 Kotlin metadata, @Metadata 注解原样保留.
# ProGuard 只有认识 metadata 的全部内容才能处理它, 而截至 ProGuard 7.10.0 与 proguard-core 9.4.1 它还不支持 Kotlin 2.5:
# 不认识 returnsResultOf 契约, 读 kotlin-stdlib 2.5.0 时以 "Encountered unknown enum value for KmEffectType" 失败.
# 桌面端不混淆, 类与成员的名称不变; 被裁剪或优化掉的成员仍会留在 metadata 里.
-dontprocesskotlinmetadata
-keepattributes Kotlin
-keepattributes Annotation
-keepattributes RuntimeVisibleAnnotations

-keep @kotlinx.serialization.Serializable class * {*;} # Somehow kotlinx-serialization 官方的规则仍然会导致 Serializer not found, 所以干脆直接都 keep

-keep class ** implements org.openani.mediamp.MediampPlayerFactory { *; }
# ServiceLoader looks up META-INF/services/<interface binary name>; the interfaces must
# keep their original names (mediamp-mpv registers MpvMediampPlayerSurfaceProvider and
# MpvMediampPlayerFactory through these).
-keep interface org.openani.mediamp.MediampPlayerFactory
-keep interface org.openani.mediamp.compose.MediampPlayerSurfaceProvider
-keep class ** implements org.openani.mediamp.compose.MediampPlayerSurfaceProvider { *; }

-keep class ** extends com.sun.jna.Structure { *; } # JNA C struct
-keep class ** extends com.sun.jna.Library { *; } # JNA

-keep enum com.sun.jna.** { *; } # ProGuard bug https://github.com/Guardsquare/proguard/issues/450
-keep class com.jthemedetecor.** { *; } #1404 OsThemeDetector
-keep class oshi.** { *; } #1404 OsThemeDetector

# ComposeSceneTouchBridge ProGuard rules
-keep class androidx.compose.ui.awt.ComposeWindow { *; }
-keep class androidx.compose.ui.awt.ComposePanel { *; }
-keep class androidx.compose.ui.scene.ComposeContainer { *; }
-keep class androidx.compose.ui.scene.ComposeSceneMediator { *; }
-keep interface androidx.compose.ui.scene.ComposeScene { *; }

# LayoutHitTestOwner ProGuard rules
# 保持被反射调用的类
-keep class androidx.compose.foundation.HoverableNode { *; }
-keep class androidx.compose.foundation.gestures.ScrollableNode { *; }

-keep class androidx.compose.ui.scene.PlatformLayersComposeSceneImpl { *; }
-keep class androidx.compose.ui.scene.CanvasLayersComposeSceneImpl { *; }
-keep class androidx.compose.ui.scene.CanvasLayersComposeSceneImpl$AttachedComposeSceneLayer { *; }

# 保持被反射访问的字段和方法
-keepclassmembers class androidx.compose.ui.scene.PlatformLayersComposeSceneImpl {
    private *** getMainOwner();  # 反射调用的方法
}

-keepclassmembers class androidx.compose.ui.scene.CanvasLayersComposeSceneImpl {
    private *** mainOwner;       # 反射访问的字段
    private *** _layersCopyCache;
    private *** focusedLayer;
}

-keepclassmembers class androidx.compose.ui.scene.CanvasLayersComposeSceneImpl$AttachedComposeSceneLayer {
    private *** owner;           # 反射访问的字段
    private *** isInBounds(...); # 反射调用的方法
}

# ByteBuddy, for disabling Paging logging
-keep class net.bytebuddy.agent.VirtualMachine$ForHotSpot { *; }
-keep class net.bytebuddy.** { *; }

-verbose

# CMP 1.10.0-alpha01
# Caused by: java.lang.NoSuchMethodError: Method androidx.sqlite.driver.bundled.BundledSQLiteDriverKt.nativeThreadSafeMode()I not found
-keep class androidx.sqlite.driver.bundled.** { *; }
