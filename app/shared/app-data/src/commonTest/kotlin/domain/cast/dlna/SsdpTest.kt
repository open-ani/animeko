/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SsdpTest {
    @Test
    fun `search request follows the SSDP format`() {
        assertEquals(
            "M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n" +
                    "\r\n",
            Ssdp.searchRequest(Ssdp.MEDIA_RENDERER),
        )
    }

    @Test
    fun `parses a search response`() {
        val response = Ssdp.parseSearchResponse(
            "HTTP/1.1 200 OK\r\n" +
                    "CACHE-CONTROL: max-age=1800\r\n" +
                    "EXT:\r\n" +
                    "LOCATION: http://192.168.1.50:49152/description.xml\r\n" +
                    "SERVER: Linux/4.9 UPnP/1.0 Renderer/1.0\r\n" +
                    "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n" +
                    "USN: uuid:1234::urn:schemas-upnp-org:device:MediaRenderer:1\r\n" +
                    "\r\n",
        )
        assertEquals(
            SsdpSearchResponse(
                location = "http://192.168.1.50:49152/description.xml",
                searchTarget = "urn:schemas-upnp-org:device:MediaRenderer:1",
                usn = "uuid:1234::urn:schemas-upnp-org:device:MediaRenderer:1",
            ),
            response,
        )
    }

    @Test
    fun `header names are case insensitive and values may lack the space`() {
        val response = Ssdp.parseSearchResponse(
            "HTTP/1.1 200 OK\r\nLocation:http://10.0.0.2:8080/dd.xml\r\nst:upnp:rootdevice\r\n\r\n",
        )
        assertEquals("http://10.0.0.2:8080/dd.xml", response?.location)
        assertEquals("upnp:rootdevice", response?.searchTarget)
        assertNull(response?.usn)
    }

    @Test
    fun `ignores datagrams that are not successful search responses`() {
        // 其他控制点的搜索请求
        assertNull(Ssdp.parseSearchResponse(Ssdp.searchRequest(Ssdp.MEDIA_RENDERER)))
        // 设备的上线通知
        assertNull(
            Ssdp.parseSearchResponse(
                "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nLOCATION: http://192.168.1.50/dd.xml\r\n\r\n",
            ),
        )
        assertNull(Ssdp.parseSearchResponse("HTTP/1.1 500 Internal Server Error\r\nLOCATION: http://a/dd.xml\r\n\r\n"))
        // 没有 LOCATION
        assertNull(Ssdp.parseSearchResponse("HTTP/1.1 200 OK\r\nST: upnp:rootdevice\r\n\r\n"))
        assertNull(Ssdp.parseSearchResponse(""))
    }

    @Test
    fun `searches for renderers by device type and by service`() {
        assertTrue(Ssdp.MEDIA_RENDERER in Ssdp.SEARCH_TARGETS)
        assertTrue(Ssdp.AV_TRANSPORT in Ssdp.SEARCH_TARGETS)
    }
}
