package com.mog30.pulselane.core.model.sonolus

import com.mog30.pulselane.data.parser.scp.GzipOrPlainJsonReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream

class SonolusModelsParsingTest {

    @Test
    fun parsesLocalizedTextFromBothStringAndMap() {
        val fromMap = SonolusJson.instance.decodeFromString(
            LocalizedText.serializer(),
            """{"en":"Vanilla","ja":"バニラ"}""",
        )
        assertEquals("Vanilla", fromMap.resolve("en"))
        assertEquals("バニラ", fromMap.resolve("ja-JP"))
        assertEquals("Vanilla", fromMap.resolve("fr"))

        val fromString = SonolusJson.instance.decodeFromString(
            LocalizedText.serializer(),
            """"Direct Title"""",
        )
        assertEquals("Direct Title", fromString.resolve("ru"))
    }

    @Test
    fun resolvesUseItemRefFromStringAndObject() {
        val defaultRef = SonolusJson.instance.decodeFromString(
            UseItemRefJson.serializer(),
            """{"useDefault":true}""",
        )
        assertNull(defaultRef.resolveItemName())

        val stringRef = SonolusJson.instance.decodeFromString(
            UseItemRefJson.serializer(),
            """{"useDefault":false,"item":"coconut-next-sekai-1"}""",
        )
        assertEquals("coconut-next-sekai-1", stringRef.resolveItemName())

        val objectRef = SonolusJson.instance.decodeFromString(
            UseItemRefJson.serializer(),
            """{"useDefault":false,"item":{"name":"custom-skin-v2","version":4}}""",
        )
        assertEquals("custom-skin-v2", objectRef.resolveItemName())
    }

    @Test
    fun parsesAllSonolusDataDescriptorsAndGzipStream() {
        val skinJson = """
            {
              "width": 128,
              "height": 128,
              "interpolation": false,
              "sprites": [
                {
                  "name": "#LANE",
                  "x": 1, "y": 1, "w": 64, "h": 1,
                  "transform": {
                    "x1": {"x1": 1}, "y1": {"y1": 1},
                    "x2": {"x2": 1}, "y2": {"y2": 1},
                    "x3": {"x3": 1}, "y3": {"y3": 1},
                    "x4": {"x4": 1}, "y4": {"y4": 1}
                  }
                }
              ]
            }
        """.trimIndent()

        val skin = GzipOrPlainJsonReader.decode(
            gzip(skinJson),
            SkinDataJson.serializer(),
        )
        assertEquals(128, skin.width)
        assertFalse(skin.interpolation)
        assertEquals(1, skin.sprites.size)
        assertEquals("#LANE", skin.sprites[0].name)
        assertEquals(1.0, skin.sprites[0].transform.x1["x1"]!!, 1e-6)

        val effectJson = """
            {
              "clips": [
                {"name": "#PERFECT", "filename": "perfect.mp3"},
                {"name": "Sekai Critical Tap", "filename": "crit_tap.mp3"}
              ]
            }
        """.trimIndent()
        val effect = GzipOrPlainJsonReader.decode(
            ByteArrayInputStream(gzip(effectJson)),
            EffectDataJson.serializer(),
        )
        assertEquals(2, effect.clips.size)
        assertEquals("Sekai Critical Tap", effect.clips[1].name)

        val particleJson = """
            {
              "width": 1024,
              "height": 1024,
              "interpolation": false,
              "sprites": [{"x": 1, "y": 1, "w": 128, "h": 128}],
              "effects": [
                {
                  "name": "#NOTE_LINEAR_TAP_CYAN",
                  "transform": {"x1": {"x1": 1}},
                  "groups": [
                    {
                      "count": 1,
                      "particles": [
                        {
                          "sprite": 0,
                          "color": "#fff",
                          "start": 0,
                          "duration": 1,
                          "x": {},
                          "y": {"from": {"c": 0.5}, "to": {"c": 1.0}, "ease": "outCubic"},
                          "a": {"from": {"c": 0.5}, "ease": "inCubic"}
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val particle = SonolusJson.instance.decodeFromString(ParticleDataJson.serializer(), particleJson)
        assertEquals(1024, particle.width)
        assertEquals(1, particle.effects.size)
        assertEquals(
            "outCubic",
            particle.effects[0].groups[0].particles[0].y.ease,
        )

        val bgData = SonolusJson.instance.decodeFromString(
            BackgroundDataJson.serializer(),
            """{"aspectRatio": 1.0, "fit": "height", "color": "#F3E5AB"}""",
        )
        assertEquals(BackgroundFit.HEIGHT, bgData.fit)
        assertEquals("#F3E5AB", bgData.color)

        val bgCfg = SonolusJson.instance.decodeFromString(
            BackgroundConfigurationJson.serializer(),
            """{"blur": 0.25, "mask": "#80000000"}""",
        )
        assertEquals(0.25, bgCfg.blur, 1e-6)
        assertEquals("#80000000", bgCfg.mask)

        val levelData = SonolusJson.instance.decodeFromString(
            LevelDataJson.serializer(),
            """
            {
              "bgmOffset": 0.05,
              "entities": [
                {"archetype": "Initialization", "data": [{"name": "initialLife", "value": 1000}]},
                {"name": "g0", "archetype": "#TIMESCALE_GROUP", "data": []},
                {"archetype": "NormalTapNote", "data": [{"name": "#BEAT", "value": 4.0}, {"name": "#TIMESCALE_GROUP", "ref": "g0"}]}
              ]
            }
            """.trimIndent(),
        )
        assertEquals(0.05, levelData.bgmOffset, 1e-6)
        assertEquals(3, levelData.entities.size)
        assertEquals(4.0, levelData.entities[2].getValue("#BEAT")!!, 1e-6)
        assertEquals("g0", levelData.entities[2].getRef("#TIMESCALE_GROUP"))
        assertTrue(GzipOrPlainJsonReader.isGzip(gzip("hello")))
        assertFalse(GzipOrPlainJsonReader.isGzip("hello".toByteArray()))
    }

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(StandardCharsets.UTF_8)) }
        return out.toByteArray()
    }
}
