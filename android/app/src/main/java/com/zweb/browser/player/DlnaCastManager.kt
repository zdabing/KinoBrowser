package com.zweb.browser.player

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DlnaDevice(
    val id: String,
    val friendlyName: String,
    val location: String,
    val controlUrl: String,
)

object DlnaCastManager {
    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900

    suspend fun discoverDevices(timeoutMs: Int = 2500): List<DlnaDevice> = withContext(Dispatchers.IO) {
        val mSearch = buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: 2\r\n")
            append("ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)

        val locations = LinkedHashSet<String>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                soTimeout = 600
                broadcast = true
            }
            val group = InetAddress.getByName(SSDP_ADDRESS)
            socket.send(DatagramPacket(mSearch, mSearch.size, group, SSDP_PORT))

            val deadline = System.currentTimeMillis() + timeoutMs
            val recvBuf = ByteArray(4096)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val packet = DatagramPacket(recvBuf, recvBuf.size)
                    socket.receive(packet)
                    val msg = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                    val loc = msg.lines()
                        .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                        ?.substringAfter(":")?.trim()
                    if (!loc.isNullOrBlank()) locations.add(loc)
                } catch (_: Throwable) {
                    // Socket read timeout slice
                }
            }
        } catch (_: Throwable) {
            return@withContext emptyList()
        } finally {
            runCatching { socket?.close() }
        }

        locations.mapNotNull { loc -> fetchDeviceDescription(loc) }
    }

    private fun fetchDeviceDescription(locationUrl: String): DlnaDevice? = runCatching {
        val conn = (URL(locationUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2500
            readTimeout = 2500
        }
        val xml = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()

        val friendlyName = Regex("""<friendlyName>([^<]+)</friendlyName>""", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.get(1)?.trim() ?: "DLNA 设备"

        val avTransportBlock = Regex(
            """<service>.*?AVTransport.*?</service>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        ).find(xml)?.value ?: return null

        val controlPath = Regex("""<controlURL>([^<]+)</controlURL>""", RegexOption.IGNORE_CASE)
            .find(avTransportBlock)?.groupValues?.get(1)?.trim() ?: return null

        val resolvedControlUrl = URL(URL(locationUrl), controlPath).toString()
        DlnaDevice(
            id = locationUrl,
            friendlyName = friendlyName,
            location = locationUrl,
            controlUrl = resolvedControlUrl,
        )
    }.getOrNull()

    suspend fun castMedia(device: DlnaDevice, mediaUrl: String, title: String): Boolean = withContext(Dispatchers.IO) {
        val escapedUrl = escapeXml(mediaUrl)
        val escapedTitle = escapeXml(title)
        val setUriBody = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <CurrentURI>$escapedUrl</CurrentURI>
                  <CurrentURIMetaData>&lt;DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/"&gt;&lt;item id="0" parentID="-1" restricted="1"&gt;&lt;dc:title&gt;$escapedTitle&lt;/dc:title&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</CurrentURIMetaData>
                </u:SetAVTransportURI>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        val setOk = sendSoapAction(
            controlUrl = device.controlUrl,
            soapAction = "\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"",
            body = setUriBody,
        )
        if (!setOk) return@withContext false

        val playBody = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:Play xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <Speed>1</Speed>
                </u:Play>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        sendSoapAction(
            controlUrl = device.controlUrl,
            soapAction = "\"urn:schemas-upnp-org:service:AVTransport:1#Play\"",
            body = playBody,
        )
    }

    private fun sendSoapAction(controlUrl: String, soapAction: String, body: String): Boolean = runCatching {
        val conn = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 3500
            readTimeout = 3500
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPACTION", soapAction)
        }
        conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        val code = conn.responseCode
        conn.disconnect()
        code in 200..299
    }.getOrDefault(false)

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
