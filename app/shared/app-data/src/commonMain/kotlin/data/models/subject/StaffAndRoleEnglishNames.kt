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
 * Bangumi 制作人员职位 ([PersonPosition.id]) 的英文名称, 与 [PersonPosition.nameCn] 一一对应.
 *
 * 覆盖 [PersonPosition.nameCn] 中全部有中文名的职位. 服务端新增职位没有英文名时, 显示层回退中文名.
 */
internal val staffPositionEnglishNames: Map<Int, String> = mapOf(
    1 to "Original Work",
    2 to "Director",
    3 to "Script",
    4 to "Storyboard",
    5 to "Episode Director",
    6 to "Music",
    7 to "Original Character Design",
    8 to "Character Design",
    9 to "Layout",
    10 to "Series Composition",
    11 to "Art Director",
    13 to "Color Designer",
    14 to "Chief Animation Director",
    15 to "Animation Director",
    16 to "Mechanical Design",
    17 to "Director of Photography",
    18 to "Supervision",
    19 to "Prop Design",
    20 to "Key Animation",
    21 to "Second Key Animation",
    22 to "Animation Check",
    23 to "Assistant Producer",
    24 to "Associate Producer",
    25 to "Background Art",
    26 to "Color Setting",
    27 to "Digital Paint",
    28 to "Editing",
    29 to "Original Plan",
    30 to "Theme Song Arrangement",
    31 to "Theme Song Composition",
    32 to "Theme Song Lyrics",
    33 to "Theme Song Performance",
    34 to "Inserted Song Performance",
    35 to "Planning",
    36 to "Planning Producer",
    37 to "Production Manager",
    38 to "Publicity",
    39 to "Recording",
    40 to "Recording Assistant",
    41 to "Series Director",
    42 to "Production",
    43 to "Setting",
    44 to "Sound Director",
    45 to "Sound",
    46 to "Sound Effects",
    47 to "Special Effects",
    48 to "ADR Director",
    49 to "Co-Director",
    50 to "Background Setting",
    51 to "In-Between Animation",
    52 to "Executive Producer",
    56 to "Assistant Production Coordination",
    57 to "Casting Director",
    58 to "Chief Producer",
    59 to "Co-Producer",
    60 to "Dialogue Editing",
    61 to "Post-Production Coordination",
    62 to "Production Assistant",
    64 to "Production Coordination",
    65 to "Music Production",
    66 to "Special Thanks",
    67 to "Animation Work",
    69 to "CG Director",
    70 to "Mechanical Animation Director",
    71 to "Art Design",
    72 to "Assistant Director",
    74 to "Chief Director",
    75 to "3DCG",
    76 to "Production Cooperation",
    77 to "Action Animation Director",
    80 to "Supervising Producer",
    81 to "Cooperation",
    82 to "Photography",
    83 to "Production Manager Assistance",
    84 to "Setting Production",
    85 to "Music Producer",
    86 to "3DCG Director",
    87 to "Animation Producer",
    88 to "Special Effects Animation Director",
    89 to "Chief Episode Director",
    90 to "Assistant Animation Director",
    91 to "Assistant Episode Director",
    92 to "Main Animator",
)

/**
 * 角色定位 ([CharacterRole.id]) 的英文名称.
 */
internal val characterRoleEnglishNames: Map<Int, String> = mapOf(
    1 to "Main",
    2 to "Supporting",
    3 to "Guest",
)
