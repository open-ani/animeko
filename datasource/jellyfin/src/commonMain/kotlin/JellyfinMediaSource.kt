/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.datasources.jellyfin

import me.him188.ani.datasources.api.source.FactoryId
import me.him188.ani.datasources.api.source.MediaSource
import me.him188.ani.datasources.api.source.MediaSourceConfig
import me.him188.ani.datasources.api.source.MediaSourceFactory
import me.him188.ani.datasources.api.source.MediaSourceInfo
import me.him188.ani.datasources.api.source.MediaSourceKind
import me.him188.ani.datasources.api.source.get
import me.him188.ani.datasources.api.source.parameter.MediaSourceParameters
import me.him188.ani.datasources.api.source.parameter.MediaSourceParametersBuilder
import me.him188.ani.datasources.api.source.parameter.hasValue
import me.him188.ani.utils.ktor.ScopedHttpClient

class JellyfinMediaSource(
    config: MediaSourceConfig,
    client: ScopedHttpClient,
    instanceId: String = ID,
) : BaseJellyfinMediaSource(client) {
    companion object {
        const val ID = "jellyfin"
        const val AUTH_MODE_API_KEY = "apiKey"
        const val AUTH_MODE_USERNAME_PASSWORD = "usernamePassword"

        val INFO = MediaSourceInfo(
            displayName = "Jellyfin",
            description = "Jellyfin Media Server",
            websiteUrl = "https://jellyfin.org",
            iconUrl = "https://jellyfin.org/images/favicon.ico",
        )
    }

    object Parameters : MediaSourceParametersBuilder() {
        val baseUrl = string(
            "baseUrl",
            defaultProvider = { "http://localhost:8096" },
            description = "服务器地址\n示例: http://localhost:8096",
        )
        val authMode = simpleEnum(
            "authMode",
            AUTH_MODE_API_KEY,
            AUTH_MODE_USERNAME_PASSWORD,
            default = AUTH_MODE_API_KEY,
            description = "认证方式: apiKey 使用 User ID 与 API Key; usernamePassword 使用用户名与密码登录",
        )
        val userId = string(
            "userId",
            description = "仅 API Key 模式使用。可在 Jellyfin \"控制台 - 用户\" 中选择一个用户, 在浏览器地址栏找到 \"userId=\" 后面的内容",
            visibleWhen = authMode.hasValue(AUTH_MODE_API_KEY),
        )
        val apikey = string(
            "apikey",
            description = "仅 API Key 模式使用。可在 Jellyfin \"控制台 - API 秘钥\" 中添加",
            visibleWhen = authMode.hasValue(AUTH_MODE_API_KEY),
            isSensitive = true,
        )
        // SECURITY: Legacy media-source parameters are serialized as plain text in
        // MediaSourceConfig.arguments. Password authentication intentionally uses the same local
        // storage path as API-key authentication; neither secret is protected by an OS credential
        // store. An HTTP base URL also sends the login password without transport encryption.
        // Code handling logs, exports, or diagnostics must redact both secrets.
        val username = string(
            "username",
            description = "仅用户名密码模式使用",
            visibleWhen = authMode.hasValue(AUTH_MODE_USERNAME_PASSWORD),
        )
        val password = string(
            "password",
            description = "仅用户名密码模式使用",
            visibleWhen = authMode.hasValue(AUTH_MODE_USERNAME_PASSWORD),
            isSensitive = true,
        )
        val playMode = simpleEnum(
            "playMode",
            PLAY_MODE_DOWNLOAD,
            PLAY_MODE_STREAM,
            default = PLAY_MODE_DOWNLOAD,
            description = "播放模式: download 使用原始下载接口; stream 使用流媒体接口",
        )
        val transcode = boolean(
            "transcode",
            default = false,
            description = "仅 stream 模式使用。开启后由服务端转码输出 HLS 流，关闭则直出原流 (static=true)",
            visibleWhen = playMode.hasValue(PLAY_MODE_STREAM),
        )
        val transcodeBitrateMbps = string(
            "transcodeBitrateMbps",
            defaultProvider = { DEFAULT_TRANSCODE_BITRATE_MBPS.toString() },
            description = "仅 stream 转码模式使用。视频目标码率上限 (Mbps)，默认 20",
            visibleWhen = playMode.hasValue(PLAY_MODE_STREAM),
        )
    }

    class Factory : MediaSourceFactory {
        override val factoryId: FactoryId get() = FactoryId(ID)

        override val parameters: MediaSourceParameters = Parameters.build()
        override val info: MediaSourceInfo get() = INFO
        override val allowMultipleInstances: Boolean get() = true
        override fun create(
            mediaSourceId: String,
            config: MediaSourceConfig,
            client: ScopedHttpClient
        ): MediaSource = JellyfinMediaSource(config, client, instanceId = mediaSourceId)
    }

    override val kind: MediaSourceKind get() = MediaSourceKind.WEB
    override val info: MediaSourceInfo = INFO
    override val mediaSourceId: String get() = ID
    override val baseUrl = config[Parameters.baseUrl].removeSuffix("/")
    override val apiKeyQueryParameterName: String get() = "ApiKey"
    override val playMode: String = config[Parameters.playMode]
    override val transcode: Boolean = config[Parameters.transcode]
    override val transcodeBitrateMbps: Int =
        config[Parameters.transcodeBitrateMbps].trim().toIntOrNull()?.takeIf { it > 0 }
            ?: DEFAULT_TRANSCODE_BITRATE_MBPS
    private val authMode = config[Parameters.authMode]
    private val userId = config[Parameters.userId]
    private val apiKey = config[Parameters.apikey]
    private val passwordAuthenticator = if (authMode == AUTH_MODE_USERNAME_PASSWORD) {
        JellyfinPasswordAuthenticator(
            baseUrl = baseUrl,
            username = config[Parameters.username],
            password = config[Parameters.password],
            deviceId = "animeko-$instanceId",
            client = client,
        )
    } else {
        null
    }

    override suspend fun getAuthorization(): Authorization {
        return when (authMode) {
            AUTH_MODE_API_KEY -> {
                require(userId.isNotBlank()) { "Jellyfin userId must not be blank in API Key mode" }
                require(apiKey.isNotBlank()) { "Jellyfin API Key must not be blank in API Key mode" }
                Authorization(
                    userId = userId,
                    accessToken = apiKey,
                    headerValue = """MediaBrowser Token="$apiKey"""",
                )
            }

            AUTH_MODE_USERNAME_PASSWORD -> {
                val session = checkNotNull(passwordAuthenticator).getSession()
                Authorization(
                    userId = session.userId,
                    accessToken = session.accessToken,
                    headerValue = session.authorizationHeader,
                )
            }

            else -> error("Unknown Jellyfin authentication mode: $authMode")
        }
    }

    override suspend fun invalidateAuthorization(authorization: Authorization): Boolean {
        val authenticator = passwordAuthenticator ?: return false
        authenticator.invalidate(authorization.accessToken)
        return true
    }
}
