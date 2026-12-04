package app.geoshift.data

import app.geoshift.core.LatLon
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.StringReader
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory

/**
 * Hardened SAX GPX 1.0/1.1 route parser and exporter. Supports track points (<trkpt>),
 * route points (<rtept>) and fallback waypoints (<wpt>).
 */
object Gpx {
    data class ParsedRoute(val name: String, val points: List<LatLon>)

    fun parse(xml: String): ParsedRoute {
        val trkPts = ArrayList<LatLon>()
        val rtePts = ArrayList<LatLon>()
        val wptPts = ArrayList<LatLon>()
        var sawGpxRoot = false
        var trkName: String? = null
        var rteName: String? = null
        var metaName: String? = null

        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }

        val handler = object : DefaultHandler() {
            private val stack = ArrayDeque<String>()
            private var inName = false
            private var nameParent = ""
            private val nameBuf = StringBuilder()

            override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
                InputSource(StringReader(""))

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                val tag = (localName.orEmpty().ifEmpty { qName.substringAfter(':') }).lowercase(Locale.ROOT)
                val parent = stack.lastOrNull().orEmpty()
                if (stack.isEmpty() && tag == "gpx") sawGpxRoot = true
                stack.addLast(tag)
                when (tag) {
                    "trkpt" -> readPoint(attributes)?.let(trkPts::add)
                    "rtept" -> readPoint(attributes)?.let(rtePts::add)
                    "wpt" -> readPoint(attributes)?.let(wptPts::add)
                    "name" -> {
                        inName = true
                        nameParent = parent
                        nameBuf.setLength(0)
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inName) nameBuf.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                val tag = (localName.orEmpty().ifEmpty { qName.substringAfter(':') }).lowercase(Locale.ROOT)
                if (tag == "name" && inName) {
                    inName = false
                    val value = nameBuf.toString().trim()
                    if (value.isNotEmpty()) when (nameParent) {
                        "trk" -> if (trkName == null) trkName = value
                        "rte" -> if (rteName == null) rteName = value
                        "metadata", "gpx" -> if (metaName == null) metaName = value
                    }
                }
                if (stack.isNotEmpty()) stack.removeLast()
            }

            private fun readPoint(attrs: Attributes): LatLon? {
                val lat = (attrs.getValue("lat") ?: return null).trim().toDoubleOrNull() ?: return null
                val lon = (attrs.getValue("lon") ?: return null).trim().toDoubleOrNull() ?: return null
                return LatLon(lat, lon).takeIf { it.valid }
            }
        }

        try {
            factory.newSAXParser().parse(InputSource(StringReader(xml)), handler)
        } catch (_: SAXException) {
            fail("文件不是有效的 GPX 轨迹文件。")
        } catch (_: IOException) {
            fail("文件不是有效的 GPX 轨迹文件。")
        } catch (_: ParserConfigurationException) {
            fail("文件不是有效的 GPX 轨迹文件。")
        }

        if (!sawGpxRoot) fail("文件不是有效的 GPX 轨迹文件。")
        val points = trkPts.ifEmpty { rtePts }.ifEmpty { wptPts }
        if (points.size < 2) fail("GPX 文件中未找到至少 2 个有效坐标点。")
        val rawName = when {
            trkPts.isNotEmpty() -> trkName ?: rteName ?: metaName
            rtePts.isNotEmpty() -> rteName ?: trkName ?: metaName
            else -> metaName ?: trkName ?: rteName
        }.orEmpty()
        return ParsedRoute(rawName.take(120), points)
    }

    fun export(name: String, points: List<LatLon>): String = buildString(points.size * 64 + 256) {
        val safeName = escapeXml(name.ifBlank { "Geoshift Route" })
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<gpx version="1.1" creator="Geoshift" xmlns="http://www.topografix.com/GPX/1/1">""")
        appendLine("  <trk>")
        appendLine("    <name>$safeName</name>")
        appendLine("    <trkseg>")
        for (p in points) {
            append("      <trkpt lat=\"")
            append(String.format(Locale.ROOT, "%.7f", p.lat))
            append("\" lon=\"")
            append(String.format(Locale.ROOT, "%.7f", p.lon))
            appendLine("\"/>")
        }
        appendLine("    </trkseg>")
        appendLine("  </trk>")
        appendLine("</gpx>")
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (ch in s) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }
}
