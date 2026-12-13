/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.subject

/**
 * Bangumi 公共标签 ([CanonicalTagKind]) 的英文名称, 键为 Bangumi 的中文标签名.
 * 用户自定义标签不在表内, 显示时保留原文.
 */
internal val canonicalTagEnglishNames: Map<String, String> = mapOf(
    // 分类
    "短片" to "Short",
    "剧场版" to "Movie",
    "TV" to "TV",
    "OVA" to "OVA",
    "MV" to "MV",
    "CM" to "CM",
    "WEB" to "WEB",
    "PV" to "PV",
    "动态漫画" to "Motion Comic",
    // 来源
    "原创" to "Original",
    "漫画改" to "Manga Adaptation",
    "游戏改" to "Game Adaptation",
    "小说改" to "Novel Adaptation",
    // 类型
    "科幻" to "Sci-Fi",
    "喜剧" to "Comedy",
    "百合" to "Yuri",
    "校园" to "School",
    "惊悚" to "Thriller",
    "后宫" to "Harem",
    "机战" to "Mecha",
    "悬疑" to "Mystery",
    "恋爱" to "Romance",
    "奇幻" to "Fantasy",
    "推理" to "Detective",
    "运动" to "Sports",
    "耽美" to "BL",
    "音乐" to "Music",
    "战斗" to "Action",
    "冒险" to "Adventure",
    "萌系" to "Moe",
    "穿越" to "Isekai",
    "玄幻" to "Xuanhuan",
    "乙女" to "Otome",
    "恐怖" to "Horror",
    "历史" to "Historical",
    "日常" to "Slice of Life",
    "剧情" to "Drama",
    "武侠" to "Wuxia",
    "美食" to "Food",
    "职场" to "Workplace",
    // 地区
    "欧美" to "Western",
    "日本" to "Japan",
    "美国" to "USA",
    "中国" to "China",
    "法国" to "France",
    "韩国" to "Korea",
    "俄罗斯" to "Russia",
    "英国" to "UK",
    "苏联" to "USSR",
    "香港" to "Hong Kong",
    "捷克" to "Czech",
    "台湾" to "Taiwan",
    // 分级
    "R18" to "R18",
    // 受众
    "BL" to "Boys' Love",
    "GL" to "Girls' Love",
    "子供向" to "Kids",
    "女性向" to "Female",
    "少女向" to "Shoujo",
    "少年向" to "Shounen",
    "青年向" to "Seinen",
    // 设定
    "魔法少女" to "Magical Girl",
    "超能力" to "Super Power",
    "偶像" to "Idol",
    "网游" to "Online Game",
    "末世" to "Post-Apocalyptic",
    "乐队" to "Band",
    "赛博朋克" to "Cyberpunk",
    "宫廷" to "Royal Court",
    "都市" to "Urban",
    "异世界" to "Otherworld",
    "性转" to "Gender Bender",
    "龙傲天" to "Overpowered Male Lead",
    "凤傲天" to "Overpowered Female Lead",
    // 角色
    "制服" to "Uniform",
    "兽耳" to "Kemonomimi",
    "伪娘" to "Crossdressing",
    "吸血鬼" to "Vampire",
    "妹控" to "Siscon",
    "萝莉" to "Loli",
    "傲娇" to "Tsundere",
    "女仆" to "Maid",
    "巨乳" to "Large Breasts",
    "电波" to "Denpa",
    "动物" to "Animal",
    "正太" to "Shota",
    "兄控" to "Brocon",
    "僵尸" to "Zombie",
    "群像" to "Ensemble Cast",
    "美少女" to "Bishoujo",
    "美少年" to "Bishounen",
    // 情绪
    "热血" to "Hot-Blooded",
    "治愈" to "Healing",
    "温情" to "Heartwarming",
    "催泪" to "Tearjerker",
    "纯爱" to "Pure Love",
    "友情" to "Friendship",
    "致郁" to "Depressing",
    // 技术
    "黑白" to "Black and White",
    "3D" to "3D",
    "水墨" to "Ink Wash",
    "定格" to "Stop Motion",
    "粘土" to "Claymation",
    "剪纸" to "Paper Cutout",
    "转描" to "Rotoscoping",
    "三渲二" to "Cel-Shaded 3D",
    // 系列
    "高达" to "Gundam",
    "东方" to "Touhou",
    "Fate" to "Fate",
    "空之境界" to "Kara no Kyoukai",
    "柯南" to "Conan",
    "光之美少女" to "Pretty Cure",
    "哆啦A梦" to "Doraemon",
    "物语系列" to "Monogatari Series",
    "刀剑神域" to "Sword Art Online",
    "进击的巨人" to "Attack on Titan",
)
