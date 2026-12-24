/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.data.repository.subject

import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import me.him188.ani.app.data.network.RemoteSubjectService
import me.him188.ani.app.data.network.SubjectService
import me.him188.ani.app.data.persistent.database.AniDatabase
import me.him188.ani.app.data.persistent.database.createTestAniDatabase
import me.him188.ani.app.data.repository.repositoryModules
import me.him188.ani.app.domain.session.InvalidSessionReason
import me.him188.ani.app.domain.session.SessionEvent
import me.him188.ani.app.domain.session.SessionState
import me.him188.ani.app.domain.session.SessionStateProvider
import me.him188.ani.client.apis.SubjectsAniApi
import me.him188.ani.utils.ktor.ApiInvoker
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

class FollowedSubjectIdsRepositoryWiringTest {
    @Test
    fun `production repository module resolves database DAO and guests need no network`() = runBlocking {
        val database = createTestAniDatabase()
        val session = object : SessionStateProvider {
            override val stateFlow = flowOf<SessionState>(SessionState.Invalid(InvalidSessionReason.NO_TOKEN))
            override val eventFlow = emptyFlow<SessionEvent>()
        }
        val api = object : ApiInvoker<SubjectsAniApi> {
            override suspend fun <R> invoke(action: suspend SubjectsAniApi.() -> R): R = error("Unexpected network request")
        }
        val scope = this
        val app = koinApplication {
            modules(
                module {
                    single<AniDatabase> { database }
                    single<SessionStateProvider> { session }
                    single<SubjectService> { RemoteSubjectService(api, session) }
                },
                repositoryModules(getContext = { error("Unexpected platform context access") }, coroutineScope = scope),
            )
        }
        try {
            assertEquals(emptySet(), app.koin.get<FollowedSubjectIdsRepository>().followedSubjectIdsFlow().first())
        } finally {
            app.close()
            database.close()
        }
    }
}
