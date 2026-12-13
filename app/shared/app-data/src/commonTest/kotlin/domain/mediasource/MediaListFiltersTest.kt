/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource

import androidx.collection.IntSet
import me.him188.ani.app.domain.mediasource.MediaListFilters.charsToDelete
import me.him188.ani.datasources.api.EpisodeSort
import me.him188.ani.datasources.api.topic.EpisodeRange
import me.him188.ani.test.TestFactory
import me.him188.ani.test.runDynamicTests
import kotlin.test.Test
import kotlin.test.assertEquals

class MediaListFiltersTest {
    private fun IntSet.toIntArray(): IntArray {
        val array = IntArray(size)
        var i = 0
        forEach { array[i++] = it }
        return array
    }

    @Test
    fun `charsToDelete does not contains space`() {
        // 不能意外地删除空格

        assertEquals(-1, charsToDelete.toIntArray().indexOf(' '.code))
        assertEquals(-1, charsToDelete.toIntArray().indexOf('\t'.code))
    }

    @TestFactory
    fun `removeSpecials removes spaces`() = runDynamicTests {
        add("when removeWhitespace = true") {
            assertEquals("abc", removeSpecials("a b c", removeWhitespace = true))
        }
        add("when removeWhitespace = false") {
            assertEquals("a b c", removeSpecials("a b c", removeWhitespace = false))
        }
    }

    @TestFactory
    fun `removeSpecials numbers`() = runDynamicTests {
        add("超元气三姐妹") {
            assertEquals("超元气三姐妹", removeSpecials("超元气三姐妹", replaceNumbers = true))
        }
        add("中二病也要谈恋爱") {
            assertEquals("中二病也要谈恋爱", removeSpecials("中二病也要谈恋爱！", replaceNumbers = true))
        }
        add("幸运星 OVA") {
            assertEquals("幸运星 OVA", removeSpecials("幸运星 OVA", replaceNumbers = true))
        }
        add("幸运星 O V A") {
            assertEquals("幸运星 O V A", removeSpecials("幸运星 O V A", replaceNumbers = true))
        }
        add("五等份的花嫁") {
            assertEquals("五等份的花嫁", removeSpecials("五等份的花嫁", replaceNumbers = true))
        }
        add("凡人修仙传 第三季") {
            assertEquals("凡人修仙传 第3季", removeSpecials("凡人修仙传 第三季", replaceNumbers = true))
        }
        add("ソードアート・オンラインII") {
            assertEquals(
                "ソードアート オンライン2",
                removeSpecials("ソードアート・オンラインII", replaceNumbers = true),
            )
        }

    }

    @TestFactory
    fun `removeSpecials re`() = runDynamicTests {
        add("Re：从零开始的异世界生活") {
            assertEquals("Re：从零开始的异世界生活", removeSpecials("Re：从零开始的异世界生活"))
        }
        add("Re:从零开始的异世界生活") {
            assertEquals("Re 从零开始的异世界生活", removeSpecials("Re:从零开始的异世界生活"))
        }
        add("Re: 从零开始的异世界生活") {
            assertEquals(
                "Re  从零开始的异世界生活",
                removeSpecials("Re: 从零开始的异世界生活", removeWhitespace = false),
            )
            assertEquals("Re从零开始的异世界生活", removeSpecials("Re: 从零开始的异世界生活", removeWhitespace = true))
        }
        add("Re：CREATORS") {
            assertEquals("Re：CREATORS", removeSpecials("Re：CREATORS"))
        }
    }

    @TestFactory
    fun `removeSpecials movie`() = runDynamicTests {
        add("剧场版 re0") {
            assertEquals("剧场版 Re：从零开始的异世界生活", removeSpecials("剧场版 Re：从零开始的异世界生活"))
        }
        add("剧场版 with special") {
            assertEquals("剧场版 从零开始的异世界生活", removeSpecials("剧场版 从零开始的异世界生活()"))
        }
        add("剧场版 紫罗兰") {
            assertEquals("剧场版 紫罗兰永恒花园", removeSpecials("剧场版 紫罗兰永恒花园"))
        }
        add("剧场版 suffix") {
            assertEquals("紫罗兰永恒花园剧场版", removeSpecials("紫罗兰永恒花园剧场版"))
        }
        add("剧场版 suffix with space") {
            assertEquals("紫罗兰永恒花园 剧场版", removeSpecials("紫罗兰永恒花园 剧场版"))
        }
    }

    @TestFactory
    fun `removeSpecials period`() = runDynamicTests {
        add("with period") {
            assertEquals("紫罗兰永恒花园", removeSpecials("紫罗兰永恒花园。"))
        }
        add("with comma") {
            assertEquals("紫罗兰永恒花园", removeSpecials("紫罗兰永恒花园，"))
        }
        add("with comma and space") {
            assertEquals("紫罗兰永恒花园", removeSpecials("紫罗兰永恒花园， "))
        }
    }

    @TestFactory
    fun `removeSpecials seasons`() = runDynamicTests {
        add("second season") {
            assertEquals("测试 第二季", removeSpecials("测试 第二季"))
        }
    }

    @TestFactory
    fun `removeSpecials leading specials`() = runDynamicTests {
        add("remove leading specials regardless of position") {
            assertEquals("测试 第二季", removeSpecials("~~~~~~~~~~!测试 第二季"))
        }
        add("remove infix specials") {
            // 需要两个非特殊字符后才会开始删除
            assertEquals("测!!!试    第二季", removeSpecials("测!!!试!!! 第二季"))
            assertEquals("测试       第二季", removeSpecials("测试!!!!!! 第二季"))
        }
    }

    @TestFactory
    fun `removeSpecials cases`() = runDynamicTests {
        fun case(
            expected: String,
            originalTitle: String,
            removeWhitespace: Boolean = false,
            replaceNumbers: Boolean = false,
        ) {
            add("$originalTitle -> $expected") {
                assertEquals(expected, removeSpecials(originalTitle, removeWhitespace, replaceNumbers))
            }
        }

        case(
            "香格里拉 弗陇提亚 屎作猎人向神作发起挑战  第二季",
            "香格里拉·弗陇提亚～屎作猎人向神作发起挑战～ 第二季",
            removeWhitespace = false,
        )
        case(
            "香格里拉弗陇提亚屎作猎人向神作发起挑战第二季",
            "香格里拉·弗陇提亚～屎作猎人向神作发起挑战～ 第二季",
            removeWhitespace = true,
        )
        case(
            "香格里拉开拓异境粪作猎手挑战神作",
            "香格里拉・开拓异境～粪作猎手挑战神作～",
            removeWhitespace = true,
        )
        case(
            "香格里拉 开拓异境 粪作猎手挑战神作",
            "香格里拉・开拓异境～粪作猎手挑战神作～",
            removeWhitespace = false,
        )
        case(
            "五等分的新娘∬",
            "五等分的新娘∬",
            removeWhitespace = true,
        )
        case(
            "newgame",
            "new game!!",
            removeWhitespace = true,
        )
        case(
            "理科生坠入情网故尝试证明 r=1 sinθ ♡",
            "理科生坠入情网故尝试证明[r=1-sinθ]♡",
            removeWhitespace = false,
        )
        case(
            "青出于蓝 缘",
            "青出于蓝～缘～",
            removeWhitespace = false,
        )
        case(
            "博人传 火影次世代",
            "博人传-火影次世代-",
            removeWhitespace = false,
        )
        case(
            "博人传 火影次世代",
            "博人传-火影次世代",
            removeWhitespace = false,
        )
        case(
            "博人传 火影次世代",
            "博人传—火影次世代—",
            removeWhitespace = false,
        )
    }

    @TestFactory
    fun `removeSpecials keeps characters that distinguish seasons`() = runDynamicTests {
        // 搜索时这些字符是边界, 匹配时必须保留: 续作可能只比前作多一个 "？"
        add("fullwidth question mark") {
            assertEquals(
                "辉夜大小姐想让我告白？天才们的恋爱头脑战",
                removeSpecials("辉夜大小姐想让我告白？～天才们的恋爱头脑战～", removeWhitespace = true, replaceNumbers = true),
            )
            assertEquals(
                "请问您今天要来点兔子吗？？",
                removeSpecials("请问您今天要来点兔子吗？？", removeWhitespace = true, replaceNumbers = true),
            )
        }
        add("fullwidth brackets") {
            assertEquals("猫物语（黑）", removeSpecials("猫物语（黑）", removeWhitespace = true, replaceNumbers = true))
            assertEquals("伤物语〈Ⅲ冷血篇〉", removeSpecials("伤物语〈Ⅲ 冷血篇〉", removeWhitespace = true, replaceNumbers = true))
        }
        add("marker words") {
            assertEquals("机动警察剧场版2和平保卫战", removeSpecials("机动警察剧场版2 和平保卫战", removeWhitespace = true))
        }
        add("bracket after a single character") {
            assertEquals("用【循环利息 强制收回借出的魔力", removeSpecials("用【循环利息】强制收回借出的魔力"))
        }
    }

    @TestFactory
    fun `splitForSearch cases`() = runDynamicTests {
        fun case(originalTitle: String, vararg expected: String) {
            add("$originalTitle -> ${expected.toList()}") {
                assertEquals(expected.toList(), MediaListFilters.splitForSearch(originalTitle))
            }
        }

        case("葬送的芙莉莲 第二季", "葬送的芙莉莲 第二季")
        case("香格里拉·弗陇提亚～屎作猎人向神作发起挑战～ 第二季", "香格里拉", "弗陇提亚", "屎作猎人向神作发起挑战", "第二季")
        case("Fate/strange Fake", "Fate", "strange Fake")
        case("Re：从零开始的异世界生活 第三季", "Re：从零开始的异世界生活 第三季")
        case("K-ON!", "K-ON")
        case("  多个   空格\t与\u3000全角空格 ", "多个 空格 与 全角空格")
        case("~~~!测试", "测试")
        case("！！！")
        case("")

        // 括号不受最小长度限制
        case("用【循环利息】强制收回借出的魔力", "用", "循环利息", "强制收回借出的魔力")
        case("新・福音战士", "新・福音战士")

        // 只在搜索时算特殊字符的写法
        case("伤物语〈Ⅲ 冷血篇〉", "伤物语", "Ⅲ 冷血篇")
        case("请问您今天要来点兔子吗？？", "请问您今天要来点兔子吗")
        case("熊出没•重启未来", "熊出没", "重启未来")

        // 标记词
        case("剧场版 命运石之门 负荷领域的既视感", "命运石之门 负荷领域的既视感")
        case("机动警察剧场版2 和平保卫战", "机动警察", "2 和平保卫战")
        case("剧场版总集篇 OVERLORD 漆黑的英雄", "OVERLORD 漆黑的英雄")
        case("福音战士新剧场版：破", "福音战士", "破")
        case("剧场版K-ON!", "K-ON")
        case("电影少女", "电影少女")
        case("飙速宅男 GRANDE ROAD", "飙速宅男 GRANDE ROAD")
        case("猎人 OVA1 友客鑫市完结篇", "猎人", "1 友客鑫市完结篇")
    }

    @TestFactory
    fun `test ContainsSubjectName`() = runDynamicTests {
        fun case(title: String, subjectName: String, expected: Boolean) {
            add("$title matches $subjectName") {
                val context = MediaListFilterContext(
                    subjectNames = setOf(subjectName),
                    episodeSort = EpisodeSort(1),
                    null, null,
                )
                context.run {
                    assertEquals(
                        expected,
                        MediaListFilters.ContainsSubjectName.applyOn(
                            object : MediaListFilter.Candidate {
                                override val originalTitle: String get() = title
                                override val episodeRange: EpisodeRange? get() = null
                            },
                        ),
                    )
                }
            }
        }

        // subject matches title
        infix fun String.matches(title: String) {
            case(title, this, true)
        }

        // subject matches title
        infix fun String.mismatches(title: String) {
            case(title, this, false)
        }

        "哥特萝莉侦探事件簿" matches "哥特萝莉侦探事件簿"
        "哥特萝莉侦探事件薄" matches "哥特萝莉侦探事件簿"
        "败犬女主太多了" matches "败犬女主太多啦"

        "地狱少女第一季" mismatches "地。 ―关于地球的运动―"
        "地狱少女" mismatches "地。"
    }

    private fun removeSpecials(
        string: String,
        removeWhitespace: Boolean = false,
        replaceNumbers: Boolean = false,
    ) = MediaListFilters.removeSpecials(
        string,
        removeWhitespace = removeWhitespace,
        replaceNumbers = replaceNumbers,
    )
}
