/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.mediasource

import me.him188.ani.app.domain.mediasource.MediaSourceEngineHelpers.getSearchKeyword
import me.him188.ani.test.DynamicTestsBuilder
import me.him188.ani.test.TestFactory
import me.him188.ani.test.runDynamicTests
import kotlin.test.assertEquals

class MediaSourceEngineHelpersTest {
    private fun DynamicTestsBuilder.case(
        expected: String,
        originalTitle: String,
        removeSpecial: Boolean = true, // default configuration of SelectorMediaSource
        useOnlyFirstWord: Boolean = true,
    ) {
        add("$originalTitle -> $expected") {
            assertEquals(expected, getSearchKeyword(originalTitle, removeSpecial, useOnlyFirstWord))
        }
    }

    @TestFactory
    fun `getSearchKeyword cases`() = runDynamicTests {
        case("香格里拉", "香格里拉·弗陇提亚～屎作猎人向神作发起挑战～ 第二季")
        case("异世界魔王与召唤少女的奴隶魔术Ω", "异世界魔王与召唤少女的奴隶魔术Ω")
        case("天降之物f", "天降之物f")
        case("五等分的新娘＊", "五等分的新娘＊")
        case("邪神与厨二病少女’", "邪神与厨二病少女’")
        case("打工吧", "打工吧！！魔王大人")
        case("理科生坠入情网故尝试证明", "理科生坠入情网故尝试证明[r=1-sinθ]♡")
        case("命运石之门", "命运石之门 负荷领域的既视感")
        case("命运石之门", "剧场版 命运石之门 负荷领域的既视感")
        case("OVERLORD", "剧场版总集篇 OVERLORD 漆黑的英雄")
        case("Test", "Test OAD")
        case("测试", "测试OAD")
        case("Test", "OAD Test")
        case("葬送的芙莉莲", "葬送的芙莉莲 第二季")
        case("机动战士高达", "机动战士高达 GQuuuuuuX")
        case("K-ON", "K-ON!")
        case("", "")
        case("", "！！！")
    }

    @TestFactory
    fun `getSearchKeyword extends short latin first word`() = runDynamicTests {
        case("new game", "new game!")
        case("new game", "new game!!")
        case("The Marsupilamis", "The Marsupilamis")
        case("On Your Mark", "On Your Mark")
        case("NO GAME NO LIFE", "NO GAME NO LIFE 游戏人生")
        case("K RETURN OF KINGS", "K RETURN OF KINGS")
        case("O Menino e o Mundo", "O Menino e o Mundo")
        case("Le Collège Noir", "Le Collège Noir Season 2")
        case("7 SEEDS", "7 SEEDS 幻海奇情")

        // 够长的英文词只取它自己
        case("Code", "Code Geass 反叛的鲁路修")
        case("Love", "Love Live! 虹咲学园校园偶像同好会 第二季")
        case("MEGALO", "MEGALO BOX")
        case("OVERLORD", "OVERLORD IV")

        // 后面没有英文词
        case("GA", "GA 艺术科美术设计班")
        case("K", "K 第二季")
        case("86", "86 -不存在的战区-")

        // 标点是边界, 关键字不跨过去
        case("Re", "Re:CREATORS")
        case("THE BIG", "THE BIG-O")
        case("Go", "Go! Princess 光之美少女")

        // 说明季度或载体的词不取
        case("MF Ghost", "MF Ghost 2nd Season")
        case("MF Ghost", "MF Ghost Season 3")
        case("The Sisters Grimm", "The Sisters Grimm Season 2")
        case("ONE PIECE", "ONE PIECE THE MOVIE エピソードオブチョッパー")
        case("The Lego Batman", "The Lego Batman Movie")
        case("K", "K II")

        // 不全是英文的词不算
        case("JOJO的奇妙冒险", "JOJO的奇妙冒险 星尘斗士")
        case("SPY×FAMILY", "SPY×FAMILY Season 3")
        case("To", "To LOVEる -とらぶる-")
    }

    @TestFactory
    fun `getSearchKeyword skips single character prefix`() = runDynamicTests {
        case("吊带袜天使", "新 吊带袜天使")
        case("夏目友人帐", "续 夏目友人帐")
        case("循环利息", "用【循环利息】强制收回借出的魔力")
        case("KARAS", "鸦 -KARAS-")
        case("ayakashi", "怪 ～ayakashi ～")

        // 后面没有可取的词
        case("鹬", "鹬")
        case("恋", "恋 第二季")
        case("恋", "恋 2")

        // 标点连着的短前缀是名字的一部分
        case("新・福音战士", "新・福音战士剧场版：终")
    }

    @TestFactory
    fun `getSearchKeyword splits at brackets and fullwidth punctuation`() = runDynamicTests {
        case("伤物语", "伤物语〈Ⅲ 冷血篇〉")
        case("崩坏", "《崩坏：星穹铁道》二周年特别动画：「不虚此行」")
        case("灵能百分百", "《灵能百分百》动画10周年纪念特别映像")
        case("猫物语", "猫物语（黑）")
        case("女主角", "女主角？圣女？不，我是杂役女仆（自豪）！")
        case("辉夜大小姐想让我告白", "辉夜大小姐想让我告白？～天才们的恋爱头脑战～")
        case("请问您今天要来点兔子吗", "请问您今天要来点兔子吗？？")
        case("熊出没", "熊出没•重启未来")
        case("小书痴的下克上", "小书痴的下克上〜为了成为图书管理员而不择手段〜")
        case("Emerald", "『Emerald』2DMV")
    }

    @TestFactory
    fun `getSearchKeyword treats marker words as boundaries`() = runDynamicTests {
        case("机动警察", "机动警察剧场版2 和平保卫战")
        case("仙逆", "仙逆剧场版 弑仙之战")
        case("宝可梦", "剧场版宝可梦: 水都的守护神 拉帝亚斯与拉帝欧斯")
        case("猎人", "猎人 OVA1 友客鑫市完结篇")
        case("龙与虎", "龙与虎OVA 便当的精髓")
        case("银魂", "银魂总集篇 ON THEATER 2D")

        // 连着其他字的复合标记
        case("福音战士", "福音战士新剧场版：破")
        case("超级马力欧银河", "超级马力欧银河大电影")
        case("孤独摇滚", "剧场总集篇孤独摇滚！ Re:Re:")
        case("摇曳露营△", "电影版 摇曳露营△")

        // 只是含有这几个字的词
        case("酷爱电影的庞波小姐", "酷爱电影的庞波小姐")
        case("电影少女", "电影少女")
        case("最游记RELOAD", "最游记RELOAD 埋葬篇")
        case("SUPERNOVA", "SUPERNOVA")
    }

    @TestFactory
    fun `getSearchKeyword full name`() = runDynamicTests {
        fun fullName(expected: String, originalTitle: String) = case(expected, originalTitle, useOnlyFirstWord = false)

        fullName("葬送的芙莉莲 第二季", "葬送的芙莉莲 第二季")
        // 相邻的特殊字符只留一个空格
        fullName("PSYREN 决战游戏", "PSYREN -决战游戏-")
        fullName("我独自升级 第二季 起于暗影", "我独自升级 第二季 -起于暗影-")
        fullName("魔法少女小圆 新篇 叛逆的物语", "剧场版 魔法少女小圆 [新篇] 叛逆的物语")
        fullName("伤物语 Ⅲ 冷血篇", "伤物语〈Ⅲ 冷血篇〉")
        fullName("机动警察 2 和平保卫战", "机动警察剧场版2 和平保卫战")
        fullName("飙速宅男 GRANDE ROAD", "飙速宅男 GRANDE ROAD")
        fullName("新 吊带袜天使", "新 吊带袜天使")
        fullName("Fate strange Fake", "Fate/strange Fake")
    }

    @TestFactory
    fun `getSearchKeyword without removing specials`() = runDynamicTests {
        fun raw(expected: String, originalTitle: String, useOnlyFirstWord: Boolean) =
            case(expected, originalTitle, removeSpecial = false, useOnlyFirstWord = useOnlyFirstWord)

        raw("剧场版 命运石之门 负荷领域的既视感", "剧场版 命运石之门 负荷领域的既视感", useOnlyFirstWord = false)
        raw("打工吧！！魔王大人", "打工吧！！魔王大人", useOnlyFirstWord = true)
        raw("剧场版", "剧场版 命运石之门 负荷领域的既视感", useOnlyFirstWord = true)
        raw("Code", "Code Geass 反叛的鲁路修", useOnlyFirstWord = true)
        raw("The Marsupilamis", "The Marsupilamis", useOnlyFirstWord = true)
        raw("吊带袜天使", "新 吊带袜天使", useOnlyFirstWord = true)
        raw("Fate/strange", "Fate/strange Fake", useOnlyFirstWord = true)
    }
}
