/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast.dlna

import me.him188.ani.app.domain.cast.CastDevice

/**
 * 由本机转发媒体时写进媒体地址里的本机地址: [device] 要从它那一侧连得上这个地址. 无法确定时返回 `null`.
 */
internal suspend fun localAddressFor(device: CastDevice): String? = chooseLocalAddress(
    remoteHost = device.host,
    answeredAt = device.localAddress,
    networks = localIpv4Networks(),
    routed = routedLocalAddress(device.host),
)

/**
 * 从本机的地址里选出 [remoteHost] 上的设备连得上的那一个. 依次考虑:
 *
 * 1. [answeredAt], 设备应答搜索时发往的地址, 只要它还是本机的地址. 设备往它发过包, 只有这一条有实据.
 * 2. [routed], 如果它就是 [remoteHost]: 设备运行在本机上, 系统拿目的地址本身当源地址.
 * 3. 与设备在同一个网段的那张网卡的地址.
 * 4. [routed], 只要它属于一张局域网网卡.
 * 5. 任意一张局域网网卡的地址.
 *
 * 不能只看 [routed]: 代理或 VPN 接管默认路由之后, 发往其他网段的报文交给它的虚拟网卡,
 * 系统选出的就是虚拟网卡的地址 (例如 `198.18.0.1`), 那是只在本机上有意义的地址, 设备连不上.
 * 设备与本机不在一个网段并不罕见: 酒店和公寓的投屏盒子, 以及划了多个 VLAN 的家庭网络.
 *
 * @param networks 本机各张局域网网卡所在的网段. 为空 (枚举不出网卡) 时只能用 [routed].
 * @param routed 系统按路由表为发往设备的报文选的本机地址.
 */
internal fun chooseLocalAddress(
    remoteHost: String,
    answeredAt: String?,
    networks: List<Ipv4Network>,
    routed: String?,
): String? {
    if (answeredAt != null && networks.any { it.address == answeredAt }) return answeredAt
    if (routed != null && routed == remoteHost) return routed
    networks.firstOrNull { remoteHost in it }?.let { return it.address }
    if (routed != null && networks.any { it.address == routed }) return routed
    return networks.firstOrNull()?.address ?: routed
}

/**
 * 本机各张局域网网卡所在的 IPv4 网段, 不含回环与点对点链路 (蜂窝网络, VPN).
 */
internal expect fun localIpv4Networks(): List<Ipv4Network>

/**
 * 系统按路由表为发往 [remoteHost] 的报文选的本机地址. 没有到它的路由时返回 `null`.
 */
internal expect suspend fun routedLocalAddress(remoteHost: String): String?
