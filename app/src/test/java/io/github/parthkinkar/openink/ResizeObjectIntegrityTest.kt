package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.*
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.ResizeObjectIntegrity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ResizeObjectIntegrityTest {
    private val text = TextElement("t", 100f, 100f, 60f, 30f, 0f, "Keep", 13f, 0xff012345.toInt())
    private val note = StickyElement("n", 140f, 170f, 130f, 100f, 27f, "Keep ink local", 14f,
        0xff123456.toInt(), 0xffffcc88.toInt(), writeMode = true,
        link = PassageLink("p", listOf(LinkBox(10f,20f,40f,50f)))).fold()

    private fun check(raw: String) = ResizeObjectIntegrity.verified(raw, runCatching { ElementCodec.decode(raw) }.getOrDefault(emptyList()))
    private fun json(vararg e: Element) = JSONObject(ElementCodec.encode(e.toList()))
    private fun obj(doc: JSONObject, i: Int = 0) = doc.getJSONArray("elements").getJSONObject(i)

    @Test fun currentAndLegacyDefaultsAreSafe() {
        assertTrue(check(ElementCodec.encode(listOf(text, note))))
        val legacy = json(text)
        legacy.remove("version")
        obj(legacy).apply {
            remove("rot"); remove("font"); remove("bold"); remove("background")
            put("locked", false); put("layerId", NOTES_LAYER_ID)
            put("lineSpacing", 1.0); put("wordSpacing", 0); put("snap",false)
        }
        assertTrue(check(legacy.toString()))
        val sticky = json(note.opened())
        obj(sticky).put("folded",false).put("created",0)
        assertTrue(check(sticky.toString()))
    }

    @Test fun invalidUnknownAndLostFieldsBlocked() {
        val base = json(text)
        assertFalse(check(base.toString().dropLast(1)))
        assertFalse(check(base.toString()+" trailing"))
        assertFalse(check("""{"version":1,"version":1,"elements":[]}"""))
        assertFalse(check("""{"version":1,"elements":[],"elem\u0065nts":[]}"""))
        assertFalse(check("""{'version':1,'elements':[]}"""))
        val next = json(text).put("version", 999)
        assertFalse(check(next.toString()))
        assertFalse(check(json(text).put("futureMetadata","keep").toString()))
        val unknown = json(text)
        obj(unknown).put("type","futureObject")
        assertFalse(check(unknown.toString()))
        val field = json(text)
        obj(field).put("futureField",42)
        assertFalse(check(field.toString()))
        val linked = json(note)
        obj(linked).getJSONObject("link").put("futureAnchor", 10)
        assertFalse(check(linked.toString()))
        val duplicate = json(text).put("elements", JSONArray(listOf(obj(base),obj(base))))
        assertFalse(check(duplicate.toString()))
        val invalid = json(text)
        obj(invalid).put("cx","not-a-number")
        assertFalse(check(invalid.toString()))
    }

    @Test fun currentElementFamiliesAndHiddenLockFieldsSurviveProof() {
        val objects = listOf(
            text.copy(layerId="hidden", locked=true),
            note,
            ImageElement("i",11f,17f,70f,60f,23f,"asset.png",borderWidth=3f,layerId="hidden",locked=true),
            ShapeElement("s",11f,17f,70f,60f,23f,ShapeKind.RECTANGLE,123,3f,null, points=listOf(0f,1f)),
            TapeElement("tap",11f,17f,70f,60f,23f,0xff123456.toInt(),TapePattern.STRIPES),
            TableElement("tab",11f,17f,70f,60f,23f,listOf(1f),listOf(1f),listOf(TableCell(text="Cell",fontSize=18f))),
            PdfPageElement("pdf",11f,17f,70f,60f,23f,"asset.pdf",0),
            TaskMarkElement("task",11f,17f,70f,60f,23f,"task-id",12f),
            LinkMarkElement("link",11f,17f,70f,60f,23f,"notebook","page",12f,targetY=99f),
        )
        assertTrue(check(ElementCodec.encode(objects)))
        val table = json(objects[5])
        obj(table).getJSONArray("cells").getJSONObject(0).put("futureCellFormat", 1)
        assertFalse(check(table.toString()))
        val hidden = json(objects[0])
        assertFalse(ResizeObjectIntegrity.verified(hidden.toString(), listOf(text)))
    }

    @Test fun pageOffsetIsKnownButMalformedOrInapplicableOffsetIsNotSilentlyLost() {
        val link = LinkMarkElement("spot", 11f,17f,70f,60f,0f,"notebook","page",12f,targetY=99f)
        val legacy = json(link)
        assertTrue(check(legacy.toString()))
        val current = json(link)
        obj(current).put("targetPageTopOffset", 144.0)
        assertTrue(check(current.toString()))
        obj(current).put("targetPageTopOffset", 0)
        assertTrue(check(current.toString()))
        obj(current).put("targetPageTopOffset", "oops")
        assertFalse(check(current.toString()))
        val external = json(link.copy(url="https://example.test",targetPageId=null,targetY=null))
        obj(external).put("targetPageTopOffset", 144.0)
        assertFalse(check(external.toString()))
    }

    @Test fun absentAndEmptyAreDistinctFromCorrupt() {
        val root = Files.createTempDirectory("resize-read-proof").toFile()
        try {
            val absent = root.resolve("not-saved.objects.json")
            assertTrue(ResizeObjectIntegrity.verified(absent, emptyList()))
            assertFalse(ResizeObjectIntegrity.verified(absent, listOf(text)))
            absent.writeText(ElementCodec.encode(emptyList()))
            assertTrue(ResizeObjectIntegrity.verified(absent, emptyList()))
            absent.writeText("{")
            assertFalse(ResizeObjectIntegrity.verified(absent, emptyList()))
            assertEquals("{", absent.readText())
            absent.writeBytes(byteArrayOf(0xC3.toByte(), 0x28))
            assertFalse(ResizeObjectIntegrity.verified(absent, emptyList()))
        } finally { root.deleteRecursively() }
    }
}
