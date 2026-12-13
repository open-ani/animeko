/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.models.subject

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 校验制作人员职位与角色定位的英文名称词表.
 */
class StaffAndRoleEnglishNamesTest {
    /** [PersonPosition.nameCn] 非 `null` 的职位 id 集合, 词表必须与它一一对应. */
    private val positionIdsWithChineseName: Set<Int> =
        (1..92).filter { id -> PersonPosition(id).nameCn != null }.toSet()

    @Test
    fun `staff position english names cover every position with chinese name`() {
        assertEquals(positionIdsWithChineseName, staffPositionEnglishNames.keys)

        for (id in positionIdsWithChineseName) {
            val englishName = assertNotNull(
                staffPositionEnglishNames[id],
                "missing english name for person position $id",
            )
            assertTrue(englishName.isNotBlank(), "blank english name for person position $id")
        }
    }

    @Test
    fun `character role english names are not blank`() {
        for (id in 1..3) {
            val englishName = assertNotNull(
                characterRoleEnglishNames[id],
                "missing english name for character role $id",
            )
            assertTrue(englishName.isNotBlank(), "blank english name for character role $id")
        }
    }
}
