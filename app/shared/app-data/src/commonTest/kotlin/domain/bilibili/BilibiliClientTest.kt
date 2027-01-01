/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.bilibili

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class BilibiliClientTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        BilibiliClient(
            HttpClient(
                MockEngine { request ->
                    requests += request
                    handler(request)
                },
            ) {
                configureBilibiliHttpClient()
            },
            ioDispatcher = Dispatchers.Unconfined,
        )

    private fun MockRequestHandleScope.json(body: String, vararg headers: Pair<String, List<String>>) =
        respond(body, HttpStatusCode.OK, headersOf(*headers, HttpHeaders.ContentType to listOf("application/json")))

    @Test
    fun `generate qr code`() = runTest {
        val client = client {
            json("""{"code":0,"message":"0","data":{"url":"https://account.bilibili.com/h5/account-h5/auth/scan-web?qrcode_key=k","qrcode_key":"k"}}""")
        }
        assertEquals(
            BilibiliLoginQrCode("https://account.bilibili.com/h5/account-h5/auth/scan-web?qrcode_key=k", "k"),
            client.generateLoginQrCode(),
        )
    }

    @Test
    fun `poll states`() = runTest {
        var code = 86101
        val client = client {
            json("""{"code":0,"message":"0","data":{"url":"","refresh_token":"","timestamp":0,"code":$code,"message":"m"}}""")
        }
        assertEquals(BilibiliLoginPollResult.WaitingForScan, client.pollLoginQrCode("k"))
        code = 86090
        assertEquals(BilibiliLoginPollResult.WaitingForConfirmation, client.pollLoginQrCode("k"))
        code = 86038
        assertEquals(BilibiliLoginPollResult.Expired, client.pollLoginQrCode("k"))
        code = 12345
        assertEquals(12345, assertFailsWith<BilibiliApiException> { client.pollLoginQrCode("k") }.code)
        assertEquals("k", requests.last().url.parameters["qrcode_key"])
    }

    @Test
    fun `confirmed login keeps the raw cookie values from the redirect url`() = runTest {
        val url = "https://passport.biligame.com/x/passport-login/web/crossDomain?DedeUserID=42&DedeUserID__ckMd5=md5" +
                "&Expires=1&SESSDATA=abc%2C123%2Cx*y&bili_jct=jct&gourl=https%3A%2F%2Fwww.bilibili.com"
        val client = client {
            json("""{"code":0,"message":"0","data":{"url":"$url","refresh_token":"r","timestamp":1,"code":0,"message":""}}""")
        }
        val session = assertIs<BilibiliLoginPollResult.Confirmed>(client.pollLoginQrCode("k")).session
        assertEquals(42, session.mid)
        assertEquals("DedeUserID=42; DedeUserID__ckMd5=md5; SESSDATA=abc%2C123%2Cx*y; bili_jct=jct", session.cookieHeader)
        assertEquals("BilibiliSession(mid=42)", session.toString())
    }

    @Test
    fun `login session falls back to set-cookie headers`() {
        val session = BilibiliClient.parseLoginSession(
            "",
            listOf("SESSDATA=s%2C1; Path=/; Domain=bilibili.com; HttpOnly", "DedeUserID=7; Path=/", "sid=x; Path=/"),
        )
        assertEquals(7, session?.mid)
        assertEquals("SESSDATA=s%2C1; DedeUserID=7", session?.cookieHeader)
        assertNull(BilibiliClient.parseLoginSession("https://x?DedeUserID=7", emptyList()))
    }

    @Test
    fun `follow list page`() = runTest {
        val client = client {
            json(
                """{"code":0,"message":"0","ttl":1,"data":{"list":[
                  {"season_id":1,"media_id":10,"title":"A","season_type":1,"follow_status":3,"progress":"看到第12话","total_count":12,"new_ep":{"index_show":"全12话"}},
                  {"season_id":2,"media_id":20,"title":"B","follow_status":1,"progress":"","total_count":-1,"cover":"https://i0.hdslb.com/x.jpg"}
                ],"pn":2,"ps":30,"total":32}}""",
            )
        }
        val page = client.getFollowListPage(BilibiliSession(42, "SESSDATA=s"), page = 2)
        assertEquals(32, page.total)
        assertEquals(
            listOf(
                BilibiliFollow(10, 1, "A", BilibiliFollowStatus.DONE, "看到第12话", 12, null),
                BilibiliFollow(20, 2, "B", BilibiliFollowStatus.WISH, "", null, "https://i0.hdslb.com/x.jpg"),
            ),
            page.items,
        )
        val request = requests.single()
        assertEquals("42", request.url.parameters["vmid"])
        assertEquals("2", request.url.parameters["pn"])
        assertEquals("1", request.url.parameters["type"])
        assertEquals("SESSDATA=s", request.headers[HttpHeaders.Cookie])
    }

    @Test
    fun `login cookies are sent as is and not kept by the client`() = runTest {
        var setCookie = true
        val client = client {
            if (setCookie) {
                setCookie = false
                json(
                    """{"code":0,"data":{"list":[],"total":0}}""",
                    HttpHeaders.SetCookie to listOf("SESSDATA=other; Domain=.bilibili.com; Path=/"),
                )
            } else {
                json("""{"code":0,"data":{"list":[],"total":0}}""")
            }
        }
        val session = BilibiliSession(1, "SESSDATA=abc%2C123%2Cx*y; bili_jct=jct")
        client.getFollowListPage(session, 1)
        client.getFollowListPage(BilibiliSession(2, "SESSDATA=second"), 1)
        assertEquals("SESSDATA=abc%2C123%2Cx*y; bili_jct=jct", requests[0].headers[HttpHeaders.Cookie])
        assertEquals("SESSDATA=second", requests[1].headers[HttpHeaders.Cookie])
    }

    @Test
    fun `http client has no cookie storage`() {
        HttpClient(MockEngine { respond("") }) { configureBilibiliHttpClient() }.use {
            assertNull(it.pluginOrNull(HttpCookies))
        }
    }

    @Test
    fun `malformed response does not echo the body`() = runTest {
        val client = client { json("""{"code":0,"data":{"url":"https://x?SESSDATA=secret","code":"not-a-number"}}""") }
        val e = assertFailsWith<BilibiliApiException> { client.pollLoginQrCode("k") }
        assertFalse("secret" in e.message.orEmpty())
    }

    @Test
    fun `follow list error`() = runTest {
        val client = client { json("""{"code":-101,"message":"账号未登录","ttl":1}""") }
        assertEquals(-101, assertFailsWith<BilibiliApiException> { client.getFollowListPage(BilibiliSession(1, ""), 1) }.code)
    }
}
