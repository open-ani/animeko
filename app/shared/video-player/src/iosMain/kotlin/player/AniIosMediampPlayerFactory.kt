/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.player

import kotlin.coroutines.CoroutineContext
import kotlin.reflect.KClass
import me.him188.ani.app.platform.SwiftBridge
import org.openani.mediamp.MediampPlayerFactory

class AniIosMediampPlayerFactory : MediampPlayerFactory<AniIosMediampPlayer> {
    override val forClass: KClass<AniIosMediampPlayer> get() = AniIosMediampPlayer::class
    override fun create(context: Any, parentCoroutineContext: CoroutineContext): AniIosMediampPlayer =
        AniIosMediampPlayer(
            AniAVKitMediampPlayerFactory().create(context, parentCoroutineContext),
            { AniVlcMediampPlayer(SwiftBridge.createVlcPlayer(), parentCoroutineContext) },
            parentCoroutineContext,
        )
}
