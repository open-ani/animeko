/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalEpisodeFileFinderTest {
    private fun find(current: String, vararg others: String, from: Int = 1, to: Int = 2): String? =
        LocalEpisodeFileFinder.find(current, listOf(current, *others), from, to)

    @Test
    fun `finds the next episode of common naming styles`() {
        assertEquals(
            "[VCB-Studio] Title [02][Ma10p_1080p][x265_flac].mkv",
            find(
                "[VCB-Studio] Title [01][Ma10p_1080p][x265_flac].mkv",
                "[VCB-Studio] Title [02][Ma10p_1080p][x265_flac].mkv",
                "[VCB-Studio] Title [03][Ma10p_1080p][x265_flac].mkv",
                "[VCB-Studio] Title [NCOP][Ma10p_1080p][x265_flac].mkv",
            ),
        )
        assertEquals("Title.S01E02.1080p.mkv", find("Title.S01E01.1080p.mkv", "Title.S01E02.1080p.mkv"))
        assertEquals("第2集 某标题.mp4", find("第1集 开始.mp4", "第2集 某标题.mp4", "第12集.mp4"))
        assertEquals("2.mp4", find("1.mp4", "2.mp4", "10.mp4", "12.mp4"))
    }

    @Test
    fun `ignores the text after the episode number`() {
        assertEquals(
            "[Group] Title - 02v2 [1080p][89ABCDEF].mkv",
            find("[Group] Title - 01 [1080p][01234567].mkv", "[Group] Title - 02v2 [1080p][89ABCDEF].mkv"),
        )
    }

    @Test
    fun `numbers in tags equal to the episode number do not confuse it`() {
        assertEquals(
            "Title - 03 [AAC2.0].mkv",
            find("Title - 02 [AAC2.0].mkv", "Title - 01 [AAC2.0].mkv", "Title - 03 [AAC2.0].mkv", from = 2, to = 3),
        )
        assertEquals(
            "Title - 11 [10bit].mkv",
            find("Title - 10 [10bit].mkv", "Title - 09 [10bit].mkv", "Title - 11 [10bit].mkv", from = 10, to = 11),
        )
    }

    @Test
    fun `never crosses into another season`() {
        // 第 1 季第 2 集不在文件夹里, 不能拿第 2 季第 1 集顶替
        assertNull(find("Title S01E01.mkv", "Title S02E01.mkv", "Title S02E02.mkv"))
        assertNull(find("Title 1 - 01.mkv", "Title 1 - 03.mkv", "Title 2 - 01.mkv", "Title 2 - 02.mkv"))
    }

    @Test
    fun `half episodes are not the whole episode`() {
        assertNull(find("Title - 12.mkv", "Title - 13.5.mkv", from = 12, to = 13))
        assertEquals(
            "Title - 13.mkv",
            find("Title - 12.mkv", "Title - 12.5.mkv", "Title - 13.mkv", from = 12, to = 13),
        )
    }

    @Test
    fun `returns null without a matching file`() {
        assertNull(find("Title - 01.mkv"))
        assertNull(find("Title - 01.mkv", "Title - 03.mkv", "Other - 02.mkv"))
        assertNull(find("Movie.mkv", "Movie 2.mkv"))
        assertNull(find("Title - 01.mkv", "Title - 02.mkv", from = 1, to = 1))
    }

    @Test
    fun `prefers the variant closest to the current file`() {
        assertEquals(
            "Title - 02.chs.mkv",
            find("Title - 01.chs.mkv", "Title - 02.cht.mkv", "Title - 02.chs.mkv"),
        )
    }

    @Test
    fun `can go back to an earlier episode`() {
        assertEquals("Title - 09.mkv", find("Title - 10.mkv", "Title - 09.mkv", from = 10, to = 9))
    }
}
