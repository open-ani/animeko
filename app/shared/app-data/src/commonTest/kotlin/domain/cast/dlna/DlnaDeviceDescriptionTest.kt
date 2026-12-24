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
