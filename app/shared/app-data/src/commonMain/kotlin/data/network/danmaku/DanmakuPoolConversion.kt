/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.network.danmaku

import me.him188.ani.client.models.AniDanmakuOrigin
import me.him188.ani.client.models.AniDanmakuPoolItem
import me.him188.ani.danmaku.api.DanmakuContent
import me.him188.ani.danmaku.api.DanmakuInfo
import me.him188.ani.danmaku.api.DanmakuServiceId

internal fun AniDanmakuPoolItem.toDanmakuInfo(dandanplayEpisodeId: Long? = null): DanmakuInfo = DanmakuInfo(
    id = if (dandanplayEpisodeId == null) id else "dandanplay:$dandanplayEpisodeId:${origin.value}:$id",
    serviceId = when (origin) {
        AniDanmakuOrigin.ANIMEKO -> DanmakuServiceId.Animeko
        AniDanmakuOrigin.DANDANPLAY -> DanmakuServiceId.Dandanplay
        AniDanmakuOrigin.BILIBILI -> DanmakuServiceId.Bilibili
        AniDanmakuOrigin.ACFUN -> DanmakuServiceId.AcFun
        AniDanmakuOrigin.TUCAO -> DanmakuServiceId.Tucao
        AniDanmakuOrigin.BAHA -> DanmakuServiceId.Baha
    },
    senderId = senderId,
    content = DanmakuContent(playTime, color, text, location.toLocation()),
    quality = quality,
)
