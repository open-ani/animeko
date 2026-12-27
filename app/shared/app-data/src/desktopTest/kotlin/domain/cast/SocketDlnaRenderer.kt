/*
 * Copyright (C) 2024-2026 OpenAni and contributors.
 *
 * 此源代码的使用受 GNU AFFERO GENERAL PUBLIC LICENSE version 3 许可证的约束, 可以在以下链接找到该许可证.
 * Use of this source code is governed by the GNU AGPLv3 license, which can be found at the following link.
 *
 * https://github.com/open-ani/ani/blob/main/LICENSE
 */

package me.him188.ani.app.domain.cast

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.concurrent.thread

/**
 * 用真实 socket 实现的最小 DLNA MediaRenderer, 扮演电视:
 *
 * - 应答 SSDP 搜索 ([startSsdpResponder]), 提供设备描述文档;
 * - 用 XML 解析器按 SOAP 的规定解析控制请求, 不合规定的请求记入 [protocolErrors];
 * - 收到 Play 后像电视一样自己去取媒体, 取到的内容记在 [fetched].
 *
 * 播放位置按真实时间前进.
 *
 * @param avTransportControlUrl 描述文档里写的 AVTransport 控制地址. 相对地址以描述文档所在的 `/upnp/` 为基准.
 * @param renderingControlUrl 描述文档里写的 RenderingControl 控制地址.
 */
internal class SocketDlnaRenderer(
    private val avTransportControlUrl: String = "control/avt",
    private val renderingControlUrl: String = "/upnp/control/rc",
) : AutoCloseable {
    class SoapCall(val service: String, val action: String, val arguments: Map<String, String>)

    /** 渲染器取媒体的一次请求的结果. */
    class Fetched(val uri: String, val status: Int, val headers: Map<String, String>, val body: ByteArray)

    val udn: String = "uuid:" + UUID.randomUUID()
    val friendlyName = "Socket Renderer"
    val durationMillis = 120_000L

    val calls = ConcurrentLinkedQueue<SoapCall>()

    /** 不符合 UPnP 规定的请求. 测试结束时应当为空. */
    val protocolErrors = CopyOnWriteArrayList<String>()
    val fetched = CopyOnWriteArrayList<Fetched>()

    private val lock = Any()
    private var transportState = "NO_MEDIA_PRESENT"
    private var basePositionMillis = 0L
    private var playingSinceNanos: Long? = null

    @Volatile
    var uri: String? = null
        private set

    @Volatile
    var metadata: String? = null
        private set

    @Volatile
    var volume = 25
        private set

    val state: String get() = synchronized(lock) { transportState }
    val positionMillis: Long get() = synchronized(lock) { currentPosition() }

    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "SocketDlnaRenderer").apply { isDaemon = true }
    }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("0.0.0.0"), 0), 0).apply {
        executor = this@SocketDlnaRenderer.executor
        createContext("/") { exchange -> handle(exchange) }
        start()
    }
    val port: Int get() = server.address.port

    private var ssdpSocket: MulticastSocket? = null

    fun descriptionUrl(host: String): String = "http://$host:$port/upnp/description.xml"

    fun callsOf(action: String): List<SoapCall> = calls.filter { it.action == action }

    private fun currentPosition(): Long {
        val since = playingSinceNanos ?: return basePositionMillis
        return (basePositionMillis + (System.nanoTime() - since) / 1_000_000).coerceAtMost(durationMillis)
    }

    // ---------- HTTP ----------

    /** 控制请求应当发到的路径. */
    private fun controlPath(controlUrl: String) = if (controlUrl.startsWith("/")) controlUrl else "/upnp/$controlUrl"

    private fun handle(exchange: HttpExchange) {
        try {
            // 不解码, 按请求行里的原样比较
            val path = exchange.requestURI.rawPath
            when {
                exchange.requestMethod == "GET" && path == "/upnp/description.xml" ->
                    exchange.respond(200, description())

                exchange.requestMethod == "POST" && path == controlPath(avTransportControlUrl) ->
                    control(exchange, AV_TRANSPORT)

                exchange.requestMethod == "POST" && path == controlPath(renderingControlUrl) ->
                    control(exchange, RENDERING_CONTROL)

                else -> exchange.respond(404, "")
            }
        } catch (e: Throwable) {
            protocolErrors += "Renderer failed to handle ${exchange.requestURI}: $e"
            runCatching { exchange.respond(500, "") }
        } finally {
            exchange.close()
        }
    }

    private fun HttpExchange.respond(status: Int, body: String) {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", "text/xml; charset=\"utf-8\"")
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
    }

    // 控制地址写成相对路径: 设备普遍如此, 控制点要以描述文档的地址为基准解析
    private fun description() = """
        <?xml version="1.0" encoding="utf-8"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <specVersion><major>1</major><minor>0</minor></specVersion>
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>$friendlyName</friendlyName>
            <manufacturer>Animeko Tests</manufacturer>
            <modelName>Renderer</modelName>
            <UDN>$udn</UDN>
            <serviceList>
              <service>
                <serviceType>$AV_TRANSPORT</serviceType>
                <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
                <controlURL>$avTransportControlUrl</controlURL>
              </service>
              <service>
                <serviceType>$RENDERING_CONTROL</serviceType>
                <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
                <controlURL>$renderingControlUrl</controlURL>
              </service>
            </serviceList>
          </device>
        </root>
    """.trimIndent()

    private fun control(exchange: HttpExchange, service: String) {
        val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
        val call = parseCall(exchange, service, body)
        if (call == null) {
            exchange.respond(400, "")
            return
        }
        calls += call
        val result = synchronized(lock) { perform(call) }
        if (result == null) {
            exchange.respond(
                500,
                """<?xml version="1.0"?><s:Envelope xmlns:s="$SOAP_ENVELOPE" s:encodingStyle="$SOAP_ENCODING"><s:Body><s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>701</errorCode><errorDescription>Transition not available</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>""",
            )
            return
        }
        val arguments = result.entries.joinToString("") { (name, value) -> "<$name>${value.escapeXml()}</$name>" }
        exchange.respond(
            200,
            """<?xml version="1.0"?><s:Envelope xmlns:s="$SOAP_ENVELOPE" s:encodingStyle="$SOAP_ENCODING"><s:Body><u:${call.action}Response xmlns:u="$service">$arguments</u:${call.action}Response></s:Body></s:Envelope>""",
        )
    }

    /**
     * 按 UPnP Device Architecture 对控制请求的规定解析, 不合规定时记录并返回 `null`.
     */
    private fun parseCall(exchange: HttpExchange, service: String, body: String): SoapCall? {
        fun reject(message: String): SoapCall? {
            protocolErrors += message
            return null
        }

        val soapAction = exchange.requestHeaders.getFirst("SOAPACTION")
            ?: return reject("Missing SOAPACTION header")
        if (!soapAction.startsWith('"') || !soapAction.endsWith('"')) {
            return reject("SOAPACTION must be quoted: $soapAction")
        }
        val expectedPrefix = "$service#"
        if (!soapAction.trim('"').startsWith(expectedPrefix)) {
            return reject("SOAPACTION $soapAction was sent to the control URL of $service")
        }
        val action = soapAction.trim('"').removePrefix(expectedPrefix)

        val contentType = exchange.requestHeaders.getFirst("Content-Type").orEmpty()
        if (!contentType.startsWith("text/xml", ignoreCase = true)) {
            return reject("Content-Type must be text/xml: $contentType")
        }
        if (!contentType.contains("utf-8", ignoreCase = true)) {
            return reject("Content-Type must declare the utf-8 charset: $contentType")
        }

        val document = try {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(InputSource(StringReader(body)))
        } catch (e: Exception) {
            return reject("Request body of $action is not well-formed XML: $e\n$body")
        }
        val envelope = document.documentElement
        if (envelope.localName != "Envelope" || envelope.namespaceURI != SOAP_ENVELOPE) {
            return reject("Root element must be a SOAP Envelope: $body")
        }
        if (envelope.getAttributeNS(SOAP_ENVELOPE, "encodingStyle") != SOAP_ENCODING) {
            return reject("Envelope must declare the SOAP encodingStyle: $body")
        }
        val soapBody = envelope.childElements().singleOrNull { it.localName == "Body" && it.namespaceURI == SOAP_ENVELOPE }
            ?: return reject("Envelope must contain one SOAP Body: $body")
        val actionElement = soapBody.childElements().singleOrNull()
            ?: return reject("Body must contain exactly the action element: $body")
        if (actionElement.localName != action || actionElement.namespaceURI != service) {
            return reject("Action element {${actionElement.namespaceURI}}${actionElement.localName} does not match $soapAction")
        }
        val arguments = LinkedHashMap<String, String>()
        for (argument in actionElement.childElements()) {
            // 参数元素不带命名空间
            if (argument.namespaceURI != null) return reject("Argument ${argument.nodeName} must not be namespaced")
            arguments[argument.localName] = argument.textContent
        }
        if (arguments["InstanceID"] != "0") return reject("$action must address InstanceID 0: $arguments")
        return SoapCall(service, action, arguments)
    }

    /** 执行动作, 返回输出参数; 当前状态下不能执行时返回 `null`. */
    private fun perform(call: SoapCall): Map<String, String>? {
        val arguments = call.arguments
        when (call.action) {
            "SetAVTransportURI" -> {
                uri = arguments.getValue("CurrentURI")
                metadata = arguments.getValue("CurrentURIMetaData")
                transportState = "STOPPED"
                basePositionMillis = 0
                playingSinceNanos = null
            }

            "Play" -> {
                if (arguments["Speed"] != "1") protocolErrors += "Play must request Speed 1: $arguments"
                when (transportState) {
                    "NO_MEDIA_PRESENT" -> return null
                    "STOPPED" -> {
                        transportState = "TRANSITIONING"
                        val target = uri!!
                        executor.execute { load(target) }
                    }

                    "PAUSED_PLAYBACK" -> {
                        transportState = "PLAYING"
                        playingSinceNanos = System.nanoTime()
                    }
                }
            }

            "Pause" -> {
                if (transportState != "PLAYING") return null
                basePositionMillis = currentPosition()
                playingSinceNanos = null
                transportState = "PAUSED_PLAYBACK"
            }

            "Stop" -> {
                if (transportState == "NO_MEDIA_PRESENT") return null
                transportState = "STOPPED"
                basePositionMillis = 0
                playingSinceNanos = null
            }

            "Seek" -> {
                if (arguments["Unit"] != "REL_TIME") protocolErrors += "Seek must use REL_TIME: $arguments"
                if (transportState != "PLAYING" && transportState != "PAUSED_PLAYBACK") return null
                val target = arguments.getValue("Target")
                val parts = target.split(':')
                if (parts.size != 3 || parts.any { it.toIntOrNull() == null }) {
                    protocolErrors += "Seek target must be H:MM:SS: $target"
                    return null
                }
                basePositionMillis = (parts[0].toLong() * 3600 + parts[1].toLong() * 60 + parts[2].toLong()) * 1000
                if (playingSinceNanos != null) playingSinceNanos = System.nanoTime()
            }

            "GetTransportInfo" -> return mapOf(
                "CurrentTransportState" to transportState,
                "CurrentTransportStatus" to "OK",
                "CurrentSpeed" to "1",
            )

            "GetPositionInfo" -> {
                val loaded = transportState == "PLAYING" || transportState == "PAUSED_PLAYBACK"
                return mapOf(
                    "Track" to "1",
                    "TrackDuration" to formatTime(if (loaded) durationMillis else 0),
                    "TrackMetaData" to metadata.orEmpty(),
                    "TrackURI" to uri.orEmpty(),
                    "RelTime" to formatTime(currentPosition()),
                    "AbsTime" to "NOT_IMPLEMENTED",
                    "RelCount" to "2147483647",
                    "AbsCount" to "2147483647",
                )
            }

            "GetVolume" -> {
                if (arguments["Channel"] != "Master") protocolErrors += "GetVolume must address the Master channel"
                return mapOf("CurrentVolume" to volume.toString())
            }

            "SetVolume" -> {
                if (arguments["Channel"] != "Master") protocolErrors += "SetVolume must address the Master channel"
                volume = arguments.getValue("DesiredVolume").toInt()
            }

            else -> {
                protocolErrors += "Unexpected action ${call.action}"
                return null
            }
        }
        return emptyMap()
    }

    /** 像电视一样取媒体: 先取开头确认可播, 取到后开始播放. */
    private fun load(target: String) {
        val result = try {
            fetch(target, range = null)
        } catch (e: Exception) {
            protocolErrors += "Renderer could not fetch $target: $e"
            null
        }
        if (result != null) fetched += result
        synchronized(lock) {
            if (transportState != "TRANSITIONING" || uri != target) return
            if (result != null && result.status in 200..299) {
                transportState = "PLAYING"
                playingSinceNanos = System.nanoTime()
            } else {
                transportState = "STOPPED"
            }
        }
    }

    /** 以渲染器的身份请求 [target]: 不带任何应用才知道的请求头. */
    fun fetch(target: String, range: String?, method: String = "GET"): Fetched {
        val connection = URI(target).toURL().openConnection() as HttpURLConnection
        connection.useCaches = false
        connection.requestMethod = method
        connection.connectTimeout = 5_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", "SocketDlnaRenderer/1.0")
        range?.let { connection.setRequestProperty("Range", it) }
        val status = connection.responseCode
        val stream = if (status >= 400) connection.errorStream else connection.inputStream
        val body = stream?.use { it.readBytes() } ?: ByteArray(0)
        val headers = connection.headerFields.filterKeys { it != null }
            .mapKeys { it.key.lowercase() }
            .mapValues { it.value.joinToString(",") }
        connection.disconnect()
        return Fetched(target, status, headers, body)
    }

    // ---------- SSDP ----------

    /**
     * 加入 SSDP 组播组并应答对 MediaRenderer 的搜索.
     *
     * @return 应答时会用到的本机地址; 这台机器上无法使用组播 (没有可用网卡, 端口被独占) 时为空.
     */
    fun startSsdpResponder(): List<String> {
        val group = InetSocketAddress(InetAddress.getByName(SSDP_ADDRESS), SSDP_PORT)
        val socket = try {
            MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(SSDP_PORT))
            }
        } catch (_: Exception) {
            return emptyList()
        }
        val addresses = ArrayList<String>()
        for (networkInterface in NetworkInterface.getNetworkInterfaces().toList()) {
            val usable = runCatching {
                networkInterface.isUp && !networkInterface.isLoopback && !networkInterface.isPointToPoint &&
                        networkInterface.supportsMulticast()
            }.getOrDefault(false)
            val address = networkInterface.inetAddresses.toList().firstOrNull { it is Inet4Address }
            if (!usable || address == null) continue
            try {
                socket.joinGroup(group, networkInterface)
                addresses += address.hostAddress
            } catch (_: Exception) {
            }
        }
        if (addresses.isEmpty()) {
            socket.close()
            return emptyList()
        }
        ssdpSocket = socket
        thread(isDaemon = true, name = "SocketDlnaRenderer-ssdp") {
            val buffer = ByteArray(8192)
            while (!socket.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketException) {
                    break
                }
                val message = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                if (!message.startsWith("M-SEARCH")) continue
                val searchTarget = message.lineSequence()
                    .firstOrNull { it.startsWith("ST:", ignoreCase = true) }
                    ?.substringAfter(':')?.trim()
                if (searchTarget != MEDIA_RENDERER && searchTarget != AV_TRANSPORT) continue
                // 搜索发自本机, 来源地址就是收到它的那张网卡的地址
                val response = "HTTP/1.1 200 OK\r\n" +
                        "CACHE-CONTROL: max-age=1800\r\n" +
                        "EXT:\r\n" +
                        "LOCATION: ${descriptionUrl(packet.address.hostAddress)}\r\n" +
                        "SERVER: Test/1.0 UPnP/1.0 SocketDlnaRenderer/1.0\r\n" +
                        "ST: $searchTarget\r\n" +
                        "USN: $udn::$searchTarget\r\n" +
                        "\r\n"
                val bytes = response.toByteArray()
                runCatching {
                    DatagramSocket().use { it.send(DatagramPacket(bytes, bytes.size, packet.socketAddress)) }
                }
            }
        }
        return addresses
    }

    override fun close() {
        ssdpSocket?.close()
        server.stop(0)
        executor.shutdownNow()
    }

    private fun Element.childElements(): List<Element> {
        val result = ArrayList<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            (nodes.item(i) as? Element)?.let { result += it }
        }
        return result
    }

    private fun String.escapeXml(): String =
        replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun formatTime(millis: Long): String {
        val seconds = millis / 1000
        return "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    }

    companion object {
        const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"
        const val MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
        private const val SOAP_ENVELOPE = "http://schemas.xmlsoap.org/soap/envelope/"
        private const val SOAP_ENCODING = "http://schemas.xmlsoap.org/soap/encoding/"
        private const val SSDP_ADDRESS = "239.255.255.250"
        private const val SSDP_PORT = 1900
    }
}
