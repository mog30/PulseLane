package com.mog30.pulselane.audio

import com.mog30.pulselane.engine.judgment.Judgment
import com.mog30.pulselane.engine.judgment.NoteKind
import com.mog30.pulselane.engine.world.GameEventBuffer
import com.mog30.pulselane.engine.world.GameEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SfxEventRouterTest {

    private class FakeSfxBackend(
        private val available: Set<SekaiSfxKind> = SekaiSfxKind.entries.toSet(),
    ) : SfxBackend {
        val played = ArrayList<SekaiSfxKind>()
        val activeLoops = HashSet<SekaiSfxKind>()

        override fun hasClip(kind: SekaiSfxKind): Boolean = kind in available
        override fun playOneShot(kind: SekaiSfxKind, volume: Float) {
            played.add(kind)
        }
        override fun startLoop(kind: SekaiSfxKind, volume: Float) {
            activeLoops.add(kind)
        }
        override fun stopLoop(kind: SekaiSfxKind) {
            activeLoops.remove(kind)
        }
        override fun stopAllLoops() {
            activeLoops.clear()
        }
    }

    @Test
    fun routesAllNoteKindsAndEnforces20MsChordDebounce() {
        val backend = FakeSfxBackend()
        val router = SfxEventRouter(backend)
        val buf = GameEventBuffer()

        // 2 simultaneous normal taps at t=1.0 -> debounced to 1 NORMAL_PERFECT
        buf.emit(GameEventType.NOTE_JUDGED, kind = NoteKind.NORM_TAP, judgment = Judgment.PERFECT, eventTime = 1.0)
        buf.emit(GameEventType.NOTE_JUDGED, kind = NoteKind.NORM_TAP, judgment = Judgment.PERFECT, eventTime = 1.005)
        // Critical flick at t=1.0 -> CRITICAL_FLICK
        buf.emit(GameEventType.NOTE_JUDGED, kind = NoteKind.CRIT_FLICK, judgment = Judgment.PERFECT, isCritical = true, eventTime = 1.0)
        // Missed tap & damage note produce silence
        buf.emit(GameEventType.NOTE_JUDGED, kind = NoteKind.NORM_TAP, judgment = Judgment.MISS, eventTime = 1.0)
        buf.emit(GameEventType.NOTE_JUDGED, kind = NoteKind.DAMAGE, judgment = Judgment.PERFECT, eventTime = 1.0)
        // Empty lane hit -> STAGE
        buf.emit(GameEventType.EMPTY_LANE_HIT, eventTime = 1.0)

        router.onFrameEvents(buf)
        assertEquals(
            listOf(SekaiSfxKind.NORMAL_PERFECT, SekaiSfxKind.CRITICAL_FLICK, SekaiSfxKind.STAGE),
            backend.played,
        )

        // After 25ms (> 20ms debounce), next normal tap triggers again
        buf.clear()
        buf.emit(GameEventType.NOTE_JUDGED, kind = NoteKind.NORM_TAP, judgment = Judgment.PERFECT, eventTime = 1.025)
        router.onFrameEvents(buf)
        assertEquals(4, backend.played.size)
        assertEquals(SekaiSfxKind.NORMAL_PERFECT, backend.played.last())
    }

    @Test
    fun slideHoldLoopsUseReferenceCountingAndStopOnLevelComplete() {
        val backend = FakeSfxBackend()
        val router = SfxEventRouter(backend)
        val buf = GameEventBuffer()

        // Two overlapping normal slides start
        buf.emit(GameEventType.SLIDE_HOLD_START, isCritical = false, eventTime = 2.0)
        buf.emit(GameEventType.SLIDE_HOLD_START, isCritical = false, eventTime = 2.1)
        router.onFrameEvents(buf)
        assertTrue(SekaiSfxKind.NORMAL_HOLD in backend.activeLoops)

        // First slide ends -> loop must stay active while second slide holds
        buf.clear()
        buf.emit(GameEventType.SLIDE_HOLD_END, isCritical = false, eventTime = 2.5)
        router.onFrameEvents(buf)
        assertTrue(SekaiSfxKind.NORMAL_HOLD in backend.activeLoops)

        // Second slide ends -> loop stops cleanly
        buf.clear()
        buf.emit(GameEventType.SLIDE_HOLD_END, isCritical = false, eventTime = 3.0)
        router.onFrameEvents(buf)
        assertFalse(SekaiSfxKind.NORMAL_HOLD in backend.activeLoops)

        // Critical hold starts, then LEVEL_COMPLETE stops all loops
        buf.clear()
        buf.emit(GameEventType.SLIDE_HOLD_START, isCritical = true, eventTime = 4.0)
        router.onFrameEvents(buf)
        assertTrue(SekaiSfxKind.CRITICAL_HOLD in backend.activeLoops)

        buf.clear()
        buf.emit(GameEventType.LEVEL_COMPLETE, eventTime = 5.0)
        router.onFrameEvents(buf)
        assertTrue(backend.activeLoops.isEmpty())
    }

    @Test
    fun fallsBackToStandardClipsWhenCustomSekaiClipsMissing() {
        val backend = FakeSfxBackend(available = setOf(SekaiSfxKind.NORMAL_PERFECT, SekaiSfxKind.FLICK_PERFECT))
        val router = SfxEventRouter(backend)
        val buf = GameEventBuffer()

        buf.emit(GameEventType.NOTE_JUDGED, kind = NoteKind.CRIT_TAP, judgment = Judgment.PERFECT, isCritical = true, eventTime = 1.0)
        buf.emit(GameEventType.NOTE_JUDGED, kind = NoteKind.CRIT_FLICK, judgment = Judgment.PERFECT, isCritical = true, eventTime = 1.0)
        router.onFrameEvents(buf)

        assertEquals(listOf(SekaiSfxKind.NORMAL_PERFECT, SekaiSfxKind.FLICK_PERFECT), backend.played)
        assertEquals(SekaiSfxKind.CRITICAL_TRACE, SekaiSfxKind.fromSonolusName("Sekai Critical Trace"))
    }
}
