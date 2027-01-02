/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media.selector

import kotlinx.coroutines.flow.first
import me.him188.ani.app.domain.media.LocalFileMedia
import me.him188.ani.app.domain.media.fetch.MediaFetchSession
import me.him188.ani.app.domain.mediasource.GetMediaSelectorSourceTiersUseCase
import me.him188.ani.app.domain.mediasource.GetPreferredWebMediaSourceUseCase
import me.him188.ani.app.domain.settings.GetMediaSelectorSettingsFlowUseCase
import me.him188.ani.app.domain.usecase.GlobalKoin
import me.him188.ani.app.domain.usecase.UseCase
import me.him188.ani.datasources.api.Media
import me.him188.ani.datasources.api.source.MediaSourceKind
import org.koin.core.Koin
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

interface MediaSelectorAutoSelectUseCase : UseCase {
    /**
     * @param lastPlayed 之前稳定播放的在线资源来自哪里. 用户没有手动选过 Web 源, 或手动选过的源有线路在本次访问失败时, 优先用它的源;
     * 手动选的就是这个源时, 优先用它的线路. 只在偏好在线资源时有效.
     * @param failedLines 本次播放页访问内加载或播放失败过的在线线路; 自动选择将其排在同匹配等级的未失败候选之后, 但不排除.
     * @return 这次自动选择的结果.
     */
    suspend operator fun invoke(
        session: MediaFetchSession,
        mediaSelector: MediaSelector,
        lastPlayed: PlayedWebLine? = null,
        failedLines: Set<PlayedWebLine> = emptySet(),
    ): MediaAutoSelectOutcome
}

/**
 * 在线资源所属的数据源, 条目页面与线路.
 *
 * @param subjectName 源里的条目名, 即 [me.him188.ani.datasources.api.MediaProperties.subjectName].
 * @param alliance 线路名, 即 [me.him188.ani.datasources.api.MediaProperties.alliance].
 */
data class PlayedWebLine(val mediaSourceId: String, val subjectName: String?, val alliance: String)

internal fun Media.toWebLineOrNull(): PlayedWebLine? =
    if (kind == MediaSourceKind.WEB && !LocalFileMedia.isLocalFile(this)) {
        PlayedWebLine(mediaSourceId, properties.subjectName, properties.alliance)
    } else null

class MediaSelectorAutoSelectUseCaseImpl(
    private val koin: Koin = GlobalKoin,
) : MediaSelectorAutoSelectUseCase, KoinComponent {
    private val getMediaSelectorSettingsFlow: GetMediaSelectorSettingsFlowUseCase by inject()
    private val getMediaSelectorSourceTiers: GetMediaSelectorSourceTiersUseCase by inject()
    private val getPreferredWebMediaSource: GetPreferredWebMediaSourceUseCase by inject()

    override suspend fun invoke(
        session: MediaFetchSession,
        mediaSelector: MediaSelector,
        lastPlayed: PlayedWebLine?,
        failedLines: Set<PlayedWebLine>,
    ): MediaAutoSelectOutcome {
        val settings = getMediaSelectorSettingsFlow().first()
        // #355 Restore a temporarily enabled source using the merged media preference.
        // Enable it before selecting: a disabled source counts as finished, and once every Web source has finished
        // the selector stops waiting for deadlines. The selector needs the same preference before deciding anyway.
        if (settings.autoEnableLastSelected) {
            val sourceId = mediaSelector.mediaSourceId.finalSelected.first()
            session.mediaSourceResults.firstOrNull { it.mediaSourceId == sourceId }?.enable()
        }

        val subjectId = session.request.first().subjectId.toIntOrNull()
        val effectiveLastPlayed = lastPlayed?.takeIf { settings.preferKind == MediaSourceKind.WEB && it !in failedLines }
        val preferredSourceId = subjectId?.let { getPreferredWebMediaSource(it).first() }?.takeUnless { id ->
            effectiveLastPlayed != null && failedLines.any { it.mediaSourceId == id }
        }
        return MediaAutoSelector(mediaSelector).select(
            session,
            MediaAutoSelector.Config(
                preferredSourceId = preferredSourceId,
                // 偏好 BT 时在线资源只是这一集没有 BT 的退路, 不能让之后的剧集也跳过 BT
                lastPlayed = effectiveLastPlayed,
                failedLines = failedLines,
                web = if (settings.preferKind == MediaSourceKind.WEB) MediaAutoSelector.Web(
                    sourceTiers = getMediaSelectorSourceTiers().first(),
                    fastSelect = settings.fastSelectWebKind,
                    exactMatchAfter = settings.fastSelectWebLowTierToleranceDuration,
                ) else null,
                fallbackToOtherKinds = true,
            ),
        )
    }

    override fun getKoin(): Koin = koin
}
