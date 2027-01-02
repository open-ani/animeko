/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.videoplayer.videoenhancement

import kotlinx.coroutines.test.runTest
import me.him188.ani.utils.video.enhancement.shader.provider.VideoEnhancementShaderProvider
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MpvVideoEnhancementShadersTest {
    @Test
    fun `mpv offers every mode including balanced`() {
        assertEquals(
            listOf(
                VideoEnhancementMode.OFF,
                VideoEnhancementMode.PERFORMANCE,
                VideoEnhancementMode.BALANCED,
                VideoEnhancementMode.QUALITY,
            ),
            mpvVideoEnhancementModes,
        )
    }

    @Test
    fun `balanced runs the Anime4K Mode A Fast preset`() {
        assertEquals(
            listOf(
                "Anime4K_Clamp_Highlights.glsl",
                "Anime4K_Restore_CNN_M.glsl",
                "Anime4K_Upscale_CNN_x2_M.glsl",
                "Anime4K_AutoDownscalePre_x2.glsl",
                "Anime4K_AutoDownscalePre_x4.glsl",
                "Anime4K_Upscale_CNN_x2_S.glsl",
            ),
            anime4kShaderNames(VideoEnhancementMode.BALANCED),
        )
    }

    @Test
    fun `quality runs the Anime4K Mode A HQ preset`() {
        assertEquals(
            listOf(
                "Anime4K_Clamp_Highlights.glsl",
                "Anime4K_Restore_CNN_VL.glsl",
                "Anime4K_Upscale_CNN_x2_VL.glsl",
                "Anime4K_AutoDownscalePre_x2.glsl",
                "Anime4K_AutoDownscalePre_x4.glsl",
                "Anime4K_Upscale_CNN_x2_M.glsl",
            ),
            anime4kShaderNames(VideoEnhancementMode.QUALITY),
        )
    }

    @Test
    fun `performance runs only Restore S and off runs nothing`() {
        assertEquals(listOf("Anime4K_Restore_CNN_S.glsl"), anime4kShaderNames(VideoEnhancementMode.PERFORMANCE))
        assertEquals(emptyList(), anime4kShaderNames(VideoEnhancementMode.OFF))
    }

    @Test
    fun `every shader of every mode is bundled`() = runTest {
        for (name in mpvVideoEnhancementModes.flatMap(::anime4kShaderNames).distinct()) {
            val source = Files.readString(VideoEnhancementShaderProvider.getShaderPath(name))
            assertTrue("//!HOOK" in source, "$name must be an mpv user shader")
        }
    }

    @Test
    fun `bundled Upscale S shader is the unmodified Anime4K v4_0_1 file`() = runTest {
        // A Windows checkout may convert the line endings to CRLF; the upstream file uses LF.
        val source = Files.readString(VideoEnhancementShaderProvider.getShaderPath("Anime4K_Upscale_CNN_x2_S.glsl"))
            .replace("\r\n", "\n")
        assertTrue(source.startsWith("// MIT License\n\n// Copyright (c) 2019-2021 bloc97"), "must keep the MIT header")
        assertTrue("//!DESC Anime4K-v3.2-Upscale-CNN-x2-(S)-Conv-4x3x3x3" in source)
        // SHA-256 of glsl/Upscale/Anime4K_Upscale_CNN_x2_S.glsl at tag v4.0.1 of https://github.com/bloc97/Anime4K
        assertEquals(
            "4c53ec2e287908f7ee7bcb266b0170421626d663576468b7d7dafc62962649a4",
            MessageDigest.getInstance("SHA-256").digest(source.encodeToByteArray())
                .joinToString("") { "%02x".format(it) },
        )
    }
}
