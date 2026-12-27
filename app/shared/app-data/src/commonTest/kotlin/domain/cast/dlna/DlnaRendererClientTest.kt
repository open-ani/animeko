/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DlnaRendererClientTest {
    private fun TestScope.fakeRenderer() =
        FakeDlnaRenderer(now = { currentTime }, StandardTestDispatcher(testScheduler))

    private fun FakeDlnaRenderer.newClient() = DlnaRendererClient(client, device)

    @Test
    fun `actions are sent as SOAP requests with escaped arguments`() = runTest {
        var soapAction: String? = null
        var contentType: String? = null
        var body: String? = null
        val httpClient = HttpClient(
            MockEngine { request ->
                soapAction = request.headers["SOAPACTION"]
                contentType = request.body.contentType?.toString()
                body = (request.body as TextContent).text
                respond("<s:Envelope><s:Body><u:SetAVTransportURIResponse/></s:Body></s:Envelope>")
            },
        ) {
            expectSuccess = false
            install(HttpTimeout)
        }
        val renderer = fakeRenderer()

        DlnaRendererClient(httpClient, renderer.device)
            .setUri("http://example.com/a.mp4?x=1&y=<2>", "<DIDL-Lite>\"t\"</DIDL-Lite>")

        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"", soapAction)
        assertEquals("text/xml; charset=utf-8", contentType)
        val text = body!!
        assertTrue("""<u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">""" in text, text)
        assertTrue("<InstanceID>0</InstanceID>" in text, text)
        assertTrue("<CurrentURI>http://example.com/a.mp4?x=1&amp;y=&lt;2&gt;</CurrentURI>" in text, text)
        assertTrue(
            "<CurrentURIMetaData>&lt;DIDL-Lite&gt;&quot;t&quot;&lt;/DIDL-Lite&gt;</CurrentURIMetaData>" in text,
            text,
        )
    }

    @Test
    fun `reads the error status of the transport`() = runTest {
        val renderer = fakeRenderer()
        renderer.failToPlay = true
        renderer.reportErrorStatus = true
        val client = renderer.newClient()

        client.setUri("http://example.com/a.mp4", "")
        client.play()
        assertEquals(DlnaTransportInfo(DlnaTransportState.TRANSITIONING, errorOccurred = false), client.getTransportInfo())

        testScheduler.advanceTimeBy(1_000)
        assertEquals(DlnaTransportInfo(DlnaTransportState.STOPPED, errorOccurred = true), client.getTransportInfo())
    }

    @Test
    fun `reads transport state and position`() = runTest {
        val renderer = fakeRenderer()
        val client = renderer.newClient()
        assertEquals(DlnaTransportState.NO_MEDIA, client.getTransportState())

        client.setUri("http://example.com/a.mp4", "")
        client.play()
        assertEquals(DlnaTransportState.TRANSITIONING, client.getTransportState())
        // 加载完成前设备不知道时长
        assertNull(client.getPositionInfo().durationMillis)

        testScheduler.advanceTimeBy(5_600)
        assertEquals(DlnaTransportState.PLAYING, client.getTransportState())
        val info = client.getPositionInfo()
        assertEquals(5_000, info.positionMillis)
        assertEquals(renderer.durationMillis, info.durationMillis)
        assertEquals("http://example.com/a.mp4", info.trackUri)

        client.pause()
        assertEquals(DlnaTransportState.PAUSED, client.getTransportState())
        client.seek(3_723_000)
        assertEquals("Seek(01:02:03)", renderer.actions.last())
    }

    @Test
    fun `a SOAP fault is reported as a rejected action`() = runTest {
        val client = fakeRenderer().newClient()

        // 没有媒体时不能播放
        val exception = assertFailsWith<DlnaActionException> { client.play() }

        assertEquals("Play", exception.action)
        assertEquals(500, exception.httpStatus)
        assertEquals(701, exception.errorCode)
        assertEquals("Transition not available", exception.errorDescription)
    }

    @Test
    fun `a non-success status without a fault body is a rejected action`() = runTest {
        val renderer = fakeRenderer()
        val httpClient = HttpClient(MockEngine { respond("Not Found", HttpStatusCode.NotFound) }) {
            expectSuccess = false
            install(HttpTimeout)
        }

        val exception = assertFailsWith<DlnaActionException> {
            DlnaRendererClient(httpClient, renderer.device).pause()
        }

        assertEquals(404, exception.httpStatus)
        assertNull(exception.errorCode)
    }

    @Test
    fun `an unreachable device is reported as an IO failure`() = runTest {
        val renderer = fakeRenderer()
        renderer.unreachable = true

        assertFailsWith<IOException> { renderer.newClient().getTransportState() }
    }

    @Test
    fun `volume is read and written through RenderingControl`() = runTest {
        val renderer = fakeRenderer()
        val client = renderer.newClient()

        assertEquals(30, client.getVolume())
        client.setVolume(55)
        assertEquals(55, renderer.volume)

        // 没有 RenderingControl 服务的设备
        val withoutVolume = DlnaRendererClient(renderer.client, renderer.device.copy(renderingControl = null))
        assertNull(withoutVolume.getVolume())
        withoutVolume.setVolume(10)
        assertEquals(55, renderer.volume)
    }

    @Test
    fun `parses time in the formats devices report`() {
        assertEquals(0, DlnaTime.parse("0:00:00"))
        assertEquals(83_000, DlnaTime.parse("00:01:23"))
        assertEquals(83_456, DlnaTime.parse("0:01:23.456"))
        assertEquals(36_000_000 + 83_000, DlnaTime.parse("10:01:23"))
        assertNull(DlnaTime.parse("NOT_IMPLEMENTED"))
        assertNull(DlnaTime.parse(""))
        assertNull(DlnaTime.parse("1:23"))
        assertNull(DlnaTime.parse("-1:00:00"))
    }

    @Test
    fun `formats seek targets with two digit hours`() {
        assertEquals("00:00:00", DlnaTime.format(0))
        assertEquals("00:01:23", DlnaTime.format(83_999))
        assertEquals("01:02:03", DlnaTime.format(3_723_000))
        assertEquals("100:00:00", DlnaTime.format(360_000_000))
        assertEquals("00:00:00", DlnaTime.format(-5))
    }

    @Test
    fun `didl metadata escapes the title and uri`() {
        val metadata = didlLiteMetadata("A & B <1>", "http://h/v.m3u8?a=1&b=2", "application/vnd.apple.mpegurl")

        assertTrue("<dc:title>A &amp; B &lt;1&gt;</dc:title>" in metadata, metadata)
        assertTrue(
            """<res protocolInfo="http-get:*:application/vnd.apple.mpegurl:*">http://h/v.m3u8?a=1&amp;b=2</res>""" in metadata,
            metadata,
        )
        assertTrue("<upnp:class>object.item.videoItem</upnp:class>" in metadata, metadata)
    }
}
