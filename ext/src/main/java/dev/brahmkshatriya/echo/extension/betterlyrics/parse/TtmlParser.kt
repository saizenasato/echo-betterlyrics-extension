package dev.brahmkshatriya.echo.extension.betterlyrics.parse

import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricLine
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsDocument
import dev.brahmkshatriya.echo.extension.betterlyrics.model.LyricsFormat
import dev.brahmkshatriya.echo.extension.betterlyrics.model.Syllable
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * Parses a TTML lyrics document into timed lines and timed syllables.
 *
 * The parser keeps the document order, keeps the original spacing between syllables,
 * reads per-line agents (vocalists), separates background vocals (`ttm:role="x-bg"`),
 * reads translations (`<translations>`), and accepts both `begin`/`end` attributes and
 * clock formats. Missing timing values are derived from child syllables; nothing is
 * invented when no timing information exists at all (such lines are dropped).
 */
object TtmlParser {

    private const val NS_TTM = "http://www.w3.org/ns/ttml#metadata"
    private const val ROLE_BACKGROUND = "x-bg"

    fun parse(xml: String): LyricsDocument {
        val root = parseXml(xml)
        if (root.localNameOf()?.equals("tt", ignoreCase = true) != true) {
            throw LyricsParseException("Not a TTML document: root element is <${root.localNameOf()}>")
        }

        val body = root.childElements().firstOrNull { it.localNameOf() == "body" }
            ?: throw LyricsParseException("TTML document has no <body>")

        val trackDurationMs = TtmlTime.parseMs(body.attribute("dur"))
        val paragraphs = body.descendantElements("p")

        val lines = mutableListOf<LyricLine>()
        val backgroundLines = mutableListOf<LyricLine>()

        paragraphs@ for (paragraph in paragraphs) {
            val pieces = mutableListOf<Piece>()
            val inheritedStart = TtmlTime.parseMs(paragraph.attribute("begin"))
            val inheritedEnd = TtmlTime.parseMs(paragraph.attribute("end"))
            collect(paragraph, inheritedStart, inheritedEnd, false, pieces)
            val merged = mergeText(pieces)

            val timedMain = merged.filter { !it.background && it.startMs != null }
            val firstStart = timedMain.minOfOrNull { it.startMs!! }
            val lastEnd = timedMain.mapNotNull { it.endMs }.maxOrNull()
            val begin = TtmlTime.parseMs(paragraph.attribute("begin"))
                ?: firstStart
                ?: continue@paragraphs
            val end = TtmlTime.parseMs(paragraph.attribute("end"))
                ?: lastEnd
                ?: begin

            val mainPieces = merged.filterNot { it.background }
            val syllables = mainPieces.filter { it.startMs != null }.map {
                Syllable(it.text.trim(), it.startMs!!, it.endMs ?: it.startMs!!)
            }
            val lineText = mainPieces.joinToString("") { it.text }
                .replace(WHITESPACE, " ")
                .trim()

            lines += LyricLine(
                startMs = begin,
                endMs = maxOf(end, begin),
                syllables = syllables,
                text = lineText,
                agent = paragraph.attribute("agent", NS_TTM)
                    ?: paragraph.attributes.getNamedItem("ttm:agent")?.nodeValue,
                key = paragraph.attrByLocalName("key")
            )

            val bgPieces = merged.filter { it.background && it.startMs != null }
            if (bgPieces.isNotEmpty()) {
                val bgStart = bgPieces.minOf { it.startMs!! }
                val bgEnd = bgPieces.mapNotNull { it.endMs }.maxOrNull() ?: bgStart
                backgroundLines += LyricLine(
                    startMs = bgStart,
                    endMs = maxOf(bgEnd, bgStart),
                    syllables = bgPieces.map { Syllable(it.text.trim(), it.startMs!!, it.endMs ?: it.startMs!!) },
                    text = bgPieces.joinToString("") { it.text }.replace(WHITESPACE, " ")
                        .trim(),
                    key = paragraph.attrByLocalName("key")
                )
            }
        }

        // Ordered by timing, as Echo highlights lines by start time.
        val orderedLines = lines.sortedBy { it.startMs }
        if (orderedLines.isEmpty()) {
            throw LyricsParseException("TTML document has no timed lyric lines")
        }

        return LyricsDocument(
            lines = orderedLines,
            format = LyricsFormat.TTML,
            language = root.attribute("lang", XMLConstants.XML_NS_URI) ?: root.attrByLocalName("lang"),
            translations = readTranslations(root),
            backgroundLines = backgroundLines.sortedBy { it.startMs },
            trackDurationMs = trackDurationMs
        )
    }

    private data class Piece(
        val text: String,
        val startMs: Long?,
        val endMs: Long?,
        val background: Boolean
    )

    private val WHITESPACE = Regex("\\s+")

    /**
     * Attaches text without timing (spaces between spans, punctuation) to the timed piece
     * before it, so that the original spacing survives without inventing timing.
     */
    private fun mergeText(pieces: List<Piece>): List<Piece> {
        val merged = mutableListOf<Piece>()
        val prefix = StringBuilder()
        for (piece in pieces) {
            if (piece.startMs == null && piece.endMs == null) {
                val last = merged.lastOrNull()
                if (last != null && last.background == piece.background) {
                    merged[merged.lastIndex] = last.copy(text = last.text + piece.text)
                } else {
                    prefix.append(piece.text)
                }
            } else {
                merged += piece
            }
        }
        if (prefix.isNotEmpty() && merged.isNotEmpty()) {
            merged[0] = merged[0].copy(text = prefix.toString() + merged[0].text)
        }
        return merged
    }

    private fun collect(
        node: Node,
        inheritedStart: Long?,
        inheritedEnd: Long?,
        background: Boolean,
        out: MutableList<Piece>
    ) {
        var cursor = node.firstChild
        while (cursor != null) {
            when (cursor.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val text = cursor.nodeValue.orEmpty()
                    if (text.isNotEmpty()) out += Piece(text, null, null, background)
                }

                Node.ELEMENT_NODE -> {
                    val element = cursor as Element
                    val name = element.localNameOf()
                    if (name == "metadata" || name == "head" || name == "translations") {
                        cursor = cursor.nextSibling
                        continue
                    }
                    val isBackground = background || element.attrByLocalName("role") == ROLE_BACKGROUND
                    val begin = TtmlTime.parseMs(element.attribute("begin")) ?: inheritedStart
                    val end = TtmlTime.parseMs(element.attribute("end")) ?: inheritedEnd
                    if (element.childElements().isEmpty()) {
                        val text = element.textContent.orEmpty()
                        if (text.isNotEmpty()) out += Piece(text, begin, end, isBackground)
                    } else {
                        collect(element, begin, end, isBackground, out)
                    }
                }
            }
            cursor = cursor.nextSibling
        }
    }

    private fun readTranslations(root: Element): Map<String, Map<String, String>> {
        val result = linkedMapOf<String, MutableMap<String, String>>()
        for (translations in root.descendantElements("translations")) {
            for (translation in translations.childElements()) {
                if (translation.localNameOf() != "translation") continue
                val language = translation.attribute("lang", XMLConstants.XML_NS_URI)
                    ?: translation.attrByLocalName("lang")
                    ?: continue
                val map = result.getOrPut(language) { linkedMapOf() }
                for (text in translation.descendantElements("text")) {
                    val key = text.attrByLocalName("for") ?: continue
                    val value = text.textContent.orEmpty().trim()
                    if (value.isNotEmpty()) map[key] = value
                }
            }
        }
        return result
    }

    private fun parseXml(xml: String): Element {
        if (xml.isBlank()) throw LyricsParseException("Empty TTML document")
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "") }
        runCatching { factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false

        val document: Document = try {
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (e: Exception) {
            throw LyricsParseException("Malformed TTML document: ${e.message}", e)
        }
        return document.documentElement
            ?: throw LyricsParseException("Malformed TTML document: no root element")
    }
}

internal fun Element.localNameOf(): String? = localName ?: nodeName?.substringAfter(':')

internal fun Element.childElements(): List<Element> {
    val list = mutableListOf<Element>()
    var child = firstChild
    while (child != null) {
        if (child.nodeType == Node.ELEMENT_NODE) list += child as Element
        child = child.nextSibling
    }
    return list
}

internal fun Element.descendantElements(localName: String): List<Element> {
    val list = mutableListOf<Element>()
    var child = firstChild
    while (child != null) {
        if (child.nodeType == Node.ELEMENT_NODE) {
            val element = child as Element
            if (element.localNameOf() == localName) list += element
            list += element.descendantElements(localName)
        }
        child = child.nextSibling
    }
    return list
}

/** Reads an attribute by local name, ignoring the namespace prefix. */
internal fun Element.attrByLocalName(localName: String): String? {
    val attributes = attributes ?: return null
    for (index in 0 until attributes.length) {
        val attribute = attributes.item(index)
        val name = attribute.localName ?: attribute.nodeName?.substringAfter(':')
        if (name == localName) return attribute.nodeValue
    }
    return null
}

/** Reads an attribute in a namespace, falling back to the prefixed name. */
internal fun Element.attribute(localName: String, namespace: String? = null): String? {
    if (namespace != null) {
        getAttributeNS(namespace, localName).takeIf { it.isNotBlank() }?.let { return it }
    }
    getAttribute(localName).takeIf { it.isNotBlank() }?.let { return it }
    return attrByLocalName(localName)
}
