/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

/**
 * 局域网内可以接收投屏的设备, 即一个 DLNA MediaRenderer.
 *
 * @param id 设备的 UDN, 设备重启或地址变化后保持不变.
 * @param name 设备自己上报的名称, 例如 "客厅的小米电视".
 * @param model 厂商与型号, 用来区分同名设备. 设备没有上报时为 `null`.
 * @param host 设备的局域网地址.
 * @param localAddress 设备应答搜索时发往的本机地址, 由本机转发媒体时让设备从这个地址取. 搜索途径分辨不出时为 `null`.
 */
data class CastDevice(
    val id: String,
    val name: String,
    val model: String?,
    val host: String,
    val avTransport: DlnaService,
    val renderingControl: DlnaService?,
    val localAddress: String? = null,
)

/**
 * 设备上的一个 UPnP 服务.
 *
 * @param serviceType 设备描述里的服务类型, 例如 `urn:schemas-upnp-org:service:AVTransport:1`. 调用动作时原样使用,
 * 设备按它声明的版本校验 `SOAPACTION`.
 * @param controlUrl 接收动作调用的绝对地址.
 */
data class DlnaService(
    val serviceType: String,
    val controlUrl: String,
)
