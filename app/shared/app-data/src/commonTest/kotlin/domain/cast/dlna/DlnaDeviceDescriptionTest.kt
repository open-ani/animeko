/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import me.him188.ani.app.domain.cast.DlnaService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DlnaDeviceDescriptionTest {
    private val location = "http://192.168.1.50:49152/upnp/description.xml"

    private fun description(
        services: String = AV_TRANSPORT_SERVICE + RENDERING_CONTROL_SERVICE,
        extra: String = "",
        urlBase: String = "",
    ) = """
        <?xml version="1.0" encoding="utf-8"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <specVersion><major>1</major><minor>0</minor></specVersion>
          $urlBase
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>客厅的电视 &amp; 音响</friendlyName>
            <manufacturer>Xiaomi</manufacturer>
            <modelName>MiTV 4</modelName>
            <UDN>uuid:9c443d47-158b-25ce-89a1-b0e5f0e4c2d1</UDN>
            <serviceList>$services</serviceList>
            $extra
          </device>
        </root>
    """.trimIndent()

    @Test
    fun `parses a media renderer`() {
        val device = assertNotNull(DlnaDeviceDescription.parse(description(), location))

        assertEquals("uuid:9c443d47-158b-25ce-89a1-b0e5f0e4c2d1", device.id)
        assertEquals("客厅的电视 & 音响", device.name)
        assertEquals("Xiaomi MiTV 4", device.model)
        assertEquals("192.168.1.50", device.host)
        assertEquals(
            DlnaService(
                "urn:schemas-upnp-org:service:AVTransport:1",
                "http://192.168.1.50:49152/upnp/control/AVTransport1",
            ),
            device.avTransport,
        )
        assertEquals(
            DlnaService(
                "urn:schemas-upnp-org:service:RenderingControl:1",
                "http://192.168.1.50:49152/RenderingControl/control",
            ),
            device.renderingControl,
        )
    }

    @Test
    fun `control urls are resolved against URLBase when present`() {
        val device = assertNotNull(
            DlnaDeviceDescription.parse(
                description(urlBase = "<URLBase>http://192.168.1.50:8200/base/</URLBase>"),
                location,
            ),
        )
        assertEquals("http://192.168.1.50:8200/base/control/AVTransport1", device.avTransport.controlUrl)
        assertEquals("http://192.168.1.50:8200/RenderingControl/control", device.renderingControl?.controlUrl)
    }

    @Test
    fun `a URLBase that is not an http url is ignored`() {
        for (urlBase in listOf("192.168.1.50:8200", "/base/", "")) {
            val device = assertNotNull(
                DlnaDeviceDescription.parse(description(urlBase = "<URLBase>$urlBase</URLBase>"), location),
                urlBase,
            )
            assertEquals("http://192.168.1.50:49152/upnp/control/AVTransport1", device.avTransport.controlUrl, urlBase)
        }
    }

    @Test
    fun `control urls with a colon in the first segment are relative`() {
        // 一类自称 Windows Media Player 的接收端是这样写的. 第一段带冒号的相对地址不是合法的 URI 引用
        val services = """
            <service>
              <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
              <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
              <SCPDURL>_urn:schemas-upnp-org:service:AVTransport_scpd.xml</SCPDURL>
              <controlURL>_urn:schemas-upnp-org:service:AVTransport_control</controlURL>
              <eventSubURL>_urn:schemas-upnp-org:service:AVTransport_event</eventSubURL>
            </service>
            <service>
              <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
              <controlURL>_urn:schemas-upnp-org:service:RenderingControl_control</controlURL>
            </service>
        """

        val device = assertNotNull(
            DlnaDeviceDescription.parse(description(services), "http://192.168.1.50:39620/description.xml"),
        )

        assertEquals(
            "http://192.168.1.50:39620/_urn:schemas-upnp-org:service:AVTransport_control",
            device.avTransport.controlUrl,
        )
        assertEquals(
            "http://192.168.1.50:39620/_urn:schemas-upnp-org:service:RenderingControl_control",
            device.renderingControl?.controlUrl,
        )

        // URLBase 没有以斜杠结尾
        val withBase = assertNotNull(
            DlnaDeviceDescription.parse(
                description(services, urlBase = "<URLBase>http://192.168.1.50:39620</URLBase>"),
                "http://192.168.1.50:39620/upnp/description.xml",
            ),
        )
        assertEquals(
            "http://192.168.1.50:39620/_urn:schemas-upnp-org:service:AVTransport_control",
            withBase.avTransport.controlUrl,
        )
    }

    @Test
    fun `relative urls are resolved against the base`() {
        val base = "http://192.168.1.50:49152/upnp/description.xml?v=2"
        fun resolve(url: String) = DlnaDeviceDescription.resolveUrl(base, url)

        assertEquals("http://192.168.1.50:49152/upnp/control", resolve("control"))
        assertEquals("http://192.168.1.50:49152/upnp/control", resolve("./control"))
        assertEquals("http://192.168.1.50:49152/control", resolve("../control"))
        assertEquals("http://192.168.1.50:49152/control", resolve("../../control"))
        assertEquals("http://192.168.1.50:49152/control", resolve("/control"))
        assertEquals("http://192.168.1.50:49152/a/b?c=../d", resolve("/a/x/../b?c=../d"))
        assertEquals(
            "http://192.168.1.50:49152/upnp/udhisapi.dll?control=uuid:1+urn:AVT",
            resolve("udhisapi.dll?control=uuid:1+urn:AVT"),
        )
        assertEquals("http://192.168.1.50:49152/upnp/description.xml?control=avt", resolve("?control=avt"))
        assertEquals("HTTP://192.168.1.60/avt", resolve("HTTP://192.168.1.60/avt"))
        assertEquals("http://192.168.1.50/control", DlnaDeviceDescription.resolveUrl("http://192.168.1.50", "control"))
        assertEquals("http://192.168.1.50/control", DlnaDeviceDescription.resolveUrl("http://192.168.1.50/", "/control"))
    }

    @Test
    fun `absolute control urls are kept`() {
        val device = assertNotNull(
            DlnaDeviceDescription.parse(
                description(
                    services = """
                        <service>
                          <serviceType>urn:schemas-upnp-org:service:AVTransport:2</serviceType>
                          <controlURL>http://192.168.1.50:7000/avt?x=1&amp;y=2</controlURL>
                        </service>
                    """,
                ),
                location,
            ),
        )
        assertEquals("urn:schemas-upnp-org:service:AVTransport:2", device.avTransport.serviceType)
        assertEquals("http://192.168.1.50:7000/avt?x=1&y=2", device.avTransport.controlUrl)
        assertNull(device.renderingControl)
    }

    @Test
    fun `finds a renderer embedded in another device`() {
        val xml = """
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <deviceType>urn:schemas-upnp-org:device:Basic:1</deviceType>
                <friendlyName>Set-top box</friendlyName>
                <UDN>uuid:root</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
                    <controlURL>/cm/control</controlURL>
                  </service>
                </serviceList>
                <deviceList>
                  <device>
                    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                    <friendlyName>Set-top box renderer</friendlyName>
                    <UDN>uuid:embedded</UDN>
                    <serviceList>$AV_TRANSPORT_SERVICE</serviceList>
                  </device>
                </deviceList>
              </device>
            </root>
        """.trimIndent()

        val device = assertNotNull(DlnaDeviceDescription.parse(xml, location))

        assertEquals("uuid:embedded", device.id)
        assertEquals("Set-top box renderer", device.name)
        assertNull(device.model)
    }

    @Test
    fun `devices without AVTransport are not cast targets`() {
        // 例如路由器或媒体服务器
        val xml = description(
            services = """
                <service>
                  <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
                  <controlURL>/cd/control</controlURL>
                </service>
            """,
        )
        assertNull(DlnaDeviceDescription.parse(xml, location))
    }

    @Test
    fun `malformed documents are rejected`() {
        assertNull(DlnaDeviceDescription.parse("", location))
        assertNull(DlnaDeviceDescription.parse("<html><body>404</body></html>", location))
        assertNull(DlnaDeviceDescription.parse(description(), "not a url"))
    }

    private companion object {
        const val AV_TRANSPORT_SERVICE = """
            <service>
              <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
              <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
              <SCPDURL>/upnp/AVTransport1.xml</SCPDURL>
              <controlURL>control/AVTransport1</controlURL>
              <eventSubURL>event/AVTransport1</eventSubURL>
            </service>
        """
        const val RENDERING_CONTROL_SERVICE = """
            <service>
              <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
              <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
              <controlURL>/RenderingControl/control</controlURL>
            </service>
        """
    }
}
