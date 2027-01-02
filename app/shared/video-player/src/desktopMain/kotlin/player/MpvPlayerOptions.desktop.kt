/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import me.him188.ani.app.videoplayer.AudioStallRecoveryControl
import me.him188.ani.utils.logging.error
import me.him188.ani.utils.logging.info
import me.him188.ani.utils.logging.logger
import me.him188.ani.utils.logging.warn
import org.openani.mediamp.MediaStatus
import org.openani.mediamp.MediampPlayer
import org.openani.mediamp.mpv.MPVHandle
import org.openani.mediamp.mpv.MpvMediampPlayer
import org.openani.mediamp.source.MediaData

private val logger = logger<MpvMediampPlayer>()

actual fun MediampPlayer.isMpv(): Boolean {
    return this is MpvMediampPlayer
}

const val MPV_HTTP_PROXY_OPTION: String = "http-proxy"

/**
 * 设置 mpv 访问网络用的 HTTP 代理, 从下一次打开资源起生效.
 *
 * @param proxy `http://[user:password@]host:port`, 用户名和密码要经过 URL 编码. `null` 表示直连.
 */
fun MediampPlayer.setMpvHttpProxy(proxy: String?) {
    if (this !is MpvMediampPlayer) return
    val applied = try {
        val handle = impl as? MPVHandle ?: return
        if (proxy != null) handle.applyNetworkTimeoutToProxy()
        handle.option(MPV_HTTP_PROXY_OPTION, proxy.orEmpty())
    } catch (e: Throwable) {
        logger.error(e) { "Failed to set the mpv proxy" }
        return
    }
    if (!applied) logger.warn { "mpv rejected the proxy" }
}

/**
 * 经代理播放 https 资源时, FFmpeg 不把 mpv 的 `network-timeout` 传给到代理的连接: 代理后面没有响应的话会一直等下去, 不会重连.
 * `rw_timeout` 会传给它, 所以用同样的时长设置一次. 用户已经在 `stream-lavf-o` 里设置了它时保持不变.
 */
private fun MPVHandle.applyNetworkTimeoutToProxy() {
    if ("rw_timeout=" in getPropertyString("options/stream-lavf-o").orEmpty()) return
    val seconds = getPropertyString("options/network-timeout")?.toDoubleOrNull()?.takeIf { it > 0 } ?: return
    val micros = (seconds * 1_000_000).toLong()
    if (!command("change-list", "stream-lavf-o", "append", "rw_timeout=$micros")) {
        logger.warn { "mpv rejected the proxy timeout" }
    }
}

actual fun MediampPlayer.applyMpvOptions(options: Map<String, String>) {
    if (options.isEmpty()) return // 不要仅仅为了应用空配置而触发 mpv 实例的懒创建
    if (this !is MpvMediampPlayer) return

    // 访问 impl 会触发 mpv 实例的创建 (mediamp 内部是 lazy 的), 此时 mediamp 自己的默认选项已经设置完毕,
    // 用户的选项在其之后应用, 因此可以覆盖它们.
    val handle = try {
        impl as? MPVHandle ?: return
    } catch (e: Throwable) {
        logger.error(e) { "Failed to obtain MPVHandle, custom mpv options are not applied" }
        return
    }

    for ((key, value) in options) {
        val applied = try {
            handle.option(key, value)
        } catch (e: Throwable) {
            logger.error(e) { "Failed to apply mpv option '$key'" }
            continue
        }
        if (applied) {
            logger.info { "Applied custom mpv option '$key=$value'" }
        } else {
            logger.warn {
                "mpv rejected custom option '$key=$value'. " +
                        "The option may not exist, its value may be invalid, or it can only be set at startup."
            }
        }
    }
}

actual fun MediampPlayer.installMpvExtraSubtitles(scope: CoroutineScope) {
    if (this !is MpvMediampPlayer) return
    scope.launch {
        var lastLoadedData: MediaData? = null
        combine(state, mediaData) { playbackState, data ->
            playbackState.mediaStatus to data
        }.collect { (status, data) ->
            if (status != MediaStatus.Ready || data == null || data === lastLoadedData) {
                return@collect
            }
            lastLoadedData = data
            val subtitles = data.extraFiles.subtitles
            if (subtitles.isEmpty()) return@collect
            val handle = try {
                impl as? MPVHandle
            } catch (e: Throwable) {
                logger.error(e) { "Failed to obtain MPVHandle for external subtitles" }
                null
            } ?: return@collect

            for (subtitle in subtitles) {
                val title = subtitle.label?.takeIf { it.isNotBlank() }
                    ?: subtitle.language?.takeIf { it.isNotBlank() }
                    ?: subtitle.uri.substringAfterLast('/').substringBefore('?')
                val args = buildList {
                    add("sub-add")
                    add(subtitle.uri)
                    add("auto")
                    add(title)
                    subtitle.language?.let { add(it) }
                }
                val ok = try {
                    handle.command(*args.toTypedArray())
                } catch (e: Throwable) {
                    logger.error(e) { "Failed to add external subtitle to mpv: ${subtitle.uri}" }
                    false
                }
                if (ok) {
                    logger.info { "Added external subtitle to mpv: ${subtitle.uri}" }
                } else {
                    logger.warn { "Failed to add external subtitle to mpv: ${subtitle.uri}" }
                }
            }
        }
    }
}

actual fun MediampPlayer.mpvAudioStallControl(): AudioStallRecoveryControl? {
    val mpvPlayer = this as? MpvMediampPlayer ?: return null
    fun <T> mpv(default: T, block: MPVHandle.() -> T): T =
        runCatching { (mpvPlayer.impl as? MPVHandle)?.block() ?: default }.getOrDefault(default)
    return object : AudioStallRecoveryControl {
        override fun isAudioPlaybackActive() = mpv(false) {
            getPropertyBooleanOrNull("core-idle") == false &&
                getPropertyBooleanOrNull("seeking") == false &&
                getPropertyBooleanOrNull("paused-for-cache") == false &&
                getPropertyBooleanOrNull("pause") == false &&
                getPropertyBooleanOrNull("eof-reached") == false &&
                !getPropertyString("current-ao").isNullOrEmpty() &&
                getPropertyString("aid").let { it != null && it != "no" }
        }
        override fun reloadAudioOutput() = mpv(false) { command("ao-reload") }
        override fun disableAudio() = mpv<String?>(null) {
            val prev = getPropertyString("options/aid")?.takeIf { it != "no" } ?: "auto"
            if (setPropertyString("aid", "no")) prev else null
        }
        override fun restoreAudio(previousTrack: String) = mpv(false) { setPropertyString("aid", previousTrack) }
        override fun isAudioDisabled() = mpv(false) { getPropertyString("aid") == "no" }
    }
}