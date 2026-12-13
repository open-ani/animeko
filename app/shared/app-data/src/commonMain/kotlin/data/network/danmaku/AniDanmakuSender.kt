/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.network.danmaku

import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.him188.ani.app.data.repository.user.UserRepository
import me.him188.ani.app.domain.foundation.ServerListFeatureHandler
import me.him188.ani.app.domain.foundation.isDanmakuRejection
import me.him188.ani.client.apis.DanmakuAniApi
import me.him188.ani.client.models.AniDanmakuInfo
import me.him188.ani.client.models.AniDanmakuLocation
import me.him188.ani.client.models.AniDanmakuPostRequest
import me.him188.ani.client.models.AniPostAniDanmakuRequest
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuLocation
import me.him188.ani.danmaku.api.canSendDanmaku
import me.him188.ani.utils.ktor.ApiInvoker
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.Uuid

sealed class SendDanmakuException(cause: Throwable? = null) : Exception(cause)
class AuthorizationFailureException(cause: Throwable?) : SendDanmakuException(cause)
class DanmakuRejectedException(cause: Throwable? = null) : SendDanmakuException(cause)
class DanmakuRateLimitedException(cause: Throwable?) : SendDanmakuException(cause)
class DanmakuSuspendedException(cause: Throwable?) : SendDanmakuException(cause)
class RequestFailedException(override val message: String?, cause: Throwable? = null) : SendDanmakuException(cause)
class NetworkErrorException(cause: Throwable?) : SendDanmakuException(cause)

class AniDanmakuSender(
    private val aniDanmakuApi: ApiInvoker<DanmakuAniApi>,
    selfIdFlow: Flow<String?>? = null,
) : KoinComponent {
    private val userRepository: UserRepository by inject()
    val selfId: Flow<String?> = selfIdFlow ?: flow {
        emitAll(userRepository.selfInfoFlow.map { it?.id?.toString() })
    }
    private val sendLock = Mutex()

    @Throws(SendDanmakuException::class, CancellationException::class)
    suspend fun send(episodeId: Int, info: DanmakuContent): DanmakuInfo = sendLock.withLock {
        if (!canSendDanmaku(info.text)) throw DanmakuRejectedException()
        try {
            try {
                aniDanmakuApi {
                    postAniDanmaku(
                        episodeId.toLong(),
                        AniPostAniDanmakuRequest(
                            info.playTimeMillis,
                            info.color,
                            info.text,
                            info.location.toAniLocation(),
                        ),
                    ).body().toDanmakuInfo()
                }
            } catch (e: ClientRequestException) {
                // 旧服务端缺少 v2 路由时返回没有业务错误码和正文的 404。
                if (e.response.status != HttpStatusCode.NotFound ||
                    e.response.headers.contains(ServerListFeatureHandler.ERROR_CODE_HEADER) ||
                    e.response.bodyAsText().isNotBlank()
                ) throw e
                aniDanmakuApi {
                    postDanmaku(
                        episodeId.toString(),
                        AniDanmakuPostRequest(
                            AniDanmakuInfo(
                                info.playTimeMillis,
                                info.color,
                                info.text,
                                info.location.toAniLocation(),
                            ),
                        ),
                    ).body()
                }
                DanmakuInfo("self:" + Uuid.random(), AniDanmakuProvider.ID, selfId.first().orEmpty(), info)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ClientRequestException) {
            throw when (e.response.status.value) {
                400, 403, 441 -> when {
                    !e.response.isDanmakuRejection() -> RequestFailedException(e.message, e)
                    e.response.status == HttpStatusCode.Forbidden -> DanmakuSuspendedException(e)
                    else -> DanmakuRejectedException(e)
                }
                401 -> AuthorizationFailureException(e)
                429 -> DanmakuRateLimitedException(e)
                else -> RequestFailedException(e.message, e)
            }
        } catch (e: Exception) {
            throw NetworkErrorException(e)
        }
    }
}

private fun DanmakuLocation.toAniLocation(): AniDanmakuLocation = when (this) {
    DanmakuLocation.TOP -> AniDanmakuLocation.TOP
    DanmakuLocation.BOTTOM -> AniDanmakuLocation.BOTTOM
    DanmakuLocation.NORMAL -> AniDanmakuLocation.NORMAL
}
