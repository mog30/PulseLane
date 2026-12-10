package com.mog30.pulselane.data.parser.sus

data class SusTimeScaleChange(
    val tick: Double,
    val timeScale: Double,
)

data class SusBpmChange(
    val tick: Double,
    val bpm: Double,
)

data class SusNote(
    val tick: Double,
    val lane: Int,
    val width: Int,
    val type: Int,
)

data class SusSlide(
    val type: Int,
    val notes: List<SusNote>,
)

data class SusScore(
    val offset: Double,
    val ticksPerBeat: Double,
    val timeScaleChanges: List<SusTimeScaleChange>,
    val bpmChanges: List<SusBpmChange>,
    val tapNotes: List<SusNote>,
    val directionalNotes: List<SusNote>,
    val slides: List<SusSlide>,
)

/**
 * Parses Sliding Universal Score (.sus) chart text into [SusScore].
 * Mirrors `Sources/sonolus-next-sekai-editor/src/sus/parse.ts`.
 */
object SusParser {

    private data class BarLength(val measure: Int, val length: Double)
    private data class BarEntry(val measure: Int, val ticksPerMeasure: Double, val ticks: Double)
    private data class RawEntry(val tick: Double, val value: String)

    fun parse(susText: String): SusScore = parse(susText.lines())

    fun parse(rawLines: List<String>): SusScore {
        val lines = mutableListOf<Pair<String, String>>()
        val measureChanges = mutableListOf<Pair<Int, Int>>()
        val meta = linkedMapOf<String, String>()
        var ticksPerBeatFromRequests: Double? = null

        for (raw in rawLines) {
            val line = raw.trim()
            if (!line.startsWith('#')) continue

            val isDataLine = line.contains(':')
            val sepIndex = line.indexOf(if (isDataLine) ':' else ' ')
            if (sepIndex == -1) continue

            val left = line.substring(1, sepIndex).trim()
            val right = line.substring(sepIndex + 1).trim()

            if (isDataLine) {
                lines.add(left to right)
            } else if (left.equals("MEASUREBS", ignoreCase = true)) {
                val base = right.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid MEASUREBS value: $right")
                measureChanges.add(0, lines.size to base)
            } else if (left.equals("REQUEST", ignoreCase = true)) {
                val unquoted = right.removeSurrounding("\"")
                if (unquoted.startsWith("ticks_per_beat ")) {
                    ticksPerBeatFromRequests = unquoted.removePrefix("ticks_per_beat ").trim().toDoubleOrNull()
                }
                meta[left.uppercase()] = right
            } else {
                meta[left.uppercase()] = right
            }
        }

        val waveOffsetRaw = meta["WAVEOFFSET"]?.removeSurrounding("\"")?.trim()
        val offset = if (waveOffsetRaw.isNullOrEmpty()) {
            0.0
        } else {
            -(waveOffsetRaw.toDoubleOrNull()
                ?: throw IllegalArgumentException("Unexpected WAVEOFFSET: $waveOffsetRaw"))
        }

        val ticksPerBeat = ticksPerBeatFromRequests ?: DEFAULT_TICKS_PER_BEAT
        require(ticksPerBeat > 0.0) { "Missing or invalid ticks_per_beat: $ticksPerBeat" }

        val barLengths = extractBarLengths(lines, measureChanges)
        val bars = buildBars(barLengths, ticksPerBeat)

        fun toTick(measure: Int, p: Int, q: Int): Double {
            val bar = bars.firstOrNull { measure >= it.measure }
                ?: throw IllegalArgumentException("Unexpected missing bar for measure $measure")
            return bar.ticks +
                (measure - bar.measure) * bar.ticksPerMeasure +
                (p.toDouble() * bar.ticksPerMeasure) / q.toDouble()
        }

        val bpms = linkedMapOf<String, Double>()
        val bpmChanges = mutableListOf<SusBpmChange>()
        val timeScaleChanges = mutableListOf<SusTimeScaleChange>()
        val tapNotes = mutableListOf<SusNote>()
        val directionalNotes = mutableListOf<SusNote>()
        val streams = linkedMapOf<String, Pair<Int, MutableList<SusNote>>>()

        for ((index, line) in lines.withIndex()) {
            val (header, data) = line
            val measureOffset = measureChanges.firstOrNull { it.first <= index }?.second ?: 0

            // Time Scale Changes (#TILxx)
            if (header.length == 5 && header.startsWith("TIL", ignoreCase = true)) {
                timeScaleChanges.addAll(parseTimeScaleChanges(data, ::toTick))
                continue
            }

            // BPM definition (#BPMxx)
            if (header.length == 5 && header.startsWith("BPM", ignoreCase = true)) {
                val bpmValue = data.toDoubleOrNull() ?: continue
                bpms[header.substring(3)] = bpmValue
                continue
            }

            // BPM changes (#xxx08)
            if (header.length == 5 && header.endsWith("08")) {
                for (raw in toRaws(header, data, measureOffset, ::toTick)) {
                    bpmChanges.add(SusBpmChange(tick = raw.tick, bpm = bpms[raw.value] ?: 0.0))
                }
                continue
            }

            // Tap notes (#xxx1x)
            if (header.length == 5 && header[3] == '1') {
                tapNotes.addAll(toNotes(header, data, measureOffset, ::toTick))
                continue
            }

            // Slide / Guide streams (#xxx3xy or #xxx9xy)
            if (header.length == 6 && (header[3] == '3' || header[3] == '9')) {
                val streamType = header[3].digitToInt()
                val key = "${header[5]}-${header[3]}"
                val parsed = toNotes(header, data, measureOffset, ::toTick)
                val existing = streams[key]
                if (existing != null) {
                    existing.second.addAll(parsed)
                } else {
                    streams[key] = streamType to parsed.toMutableList()
                }
                continue
            }

            // Directional / Easing modifier notes (#xxx5x)
            if (header.length == 5 && header[3] == '5') {
                directionalNotes.addAll(toNotes(header, data, measureOffset, ::toTick))
                continue
            }
        }

        val slides = streams.values.flatMap { (streamType, notes) ->
            splitStreamIntoSlides(streamType, notes)
        }

        return SusScore(
            offset = offset,
            ticksPerBeat = ticksPerBeat,
            timeScaleChanges = timeScaleChanges,
            bpmChanges = bpmChanges,
            tapNotes = tapNotes,
            directionalNotes = directionalNotes,
            slides = slides,
        )
    }

    private fun extractBarLengths(
        lines: List<Pair<String, String>>,
        measureChanges: List<Pair<Int, Int>>,
    ): List<BarLength> {
        val result = mutableListOf<BarLength>()
        for ((index, line) in lines.withIndex()) {
            val (header, data) = line
            if (header.length != 5 || !header.endsWith("02")) continue
            val baseMeasure = header.substring(0, 3).toIntOrNull() ?: continue
            val offset = measureChanges.firstOrNull { it.first <= index }?.second ?: 0
            val length = data.toDoubleOrNull() ?: continue
            result.add(BarLength(measure = baseMeasure + offset, length = length))
        }
        if (result.none { it.measure == 0 }) {
            result.add(BarLength(measure = 0, length = 4.0))
        }
        return result
    }

    private fun buildBars(barLengths: List<BarLength>, ticksPerBeat: Double): List<BarEntry> {
        var ticks = 0.0
        var prev: BarLength? = null
        return barLengths
            .sortedBy { it.measure }
            .map { bar ->
                if (prev != null) {
                    ticks += (bar.measure - prev!!.measure) * prev!!.length * ticksPerBeat
                }
                prev = bar
                BarEntry(
                    measure = bar.measure,
                    ticksPerMeasure = bar.length * ticksPerBeat,
                    ticks = ticks,
                )
            }
            .reversed()
    }

    private fun parseTimeScaleChanges(
        data: String,
        toTick: (measure: Int, p: Int, q: Int) -> Double,
    ): List<SusTimeScaleChange> {
        require(data.startsWith("\"") && data.endsWith("\"")) {
            "Unexpected TIL time scale change format: $data"
        }
        val inner = data.substring(1, data.length - 1)
        return inner
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { segment ->
                val quoteParts = segment.split('\'')
                require(quoteParts.size == 2) { "Invalid TIL segment: $segment" }
                val colonParts = quoteParts[1].split(':')
                require(colonParts.size == 2) { "Invalid TIL segment: $segment" }

                val measure = quoteParts[0].trim().toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid TIL measure: $segment")
                val tickOffset = colonParts[0].trim().toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid TIL tick: $segment")
                val scale = colonParts[1].trim().toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid TIL timeScale: $segment")

                SusTimeScaleChange(
                    tick = toTick(measure, 0, 1) + tickOffset,
                    timeScale = scale,
                )
            }
            .sortedBy { it.tick }
    }

    private fun toNotes(
        header: String,
        data: String,
        measureOffset: Int,
        toTick: (measure: Int, p: Int, q: Int) -> Double,
    ): List<SusNote> {
        val lane = header[4].digitToInt(36)
        return toRaws(header, data, measureOffset, toTick).map { raw ->
            SusNote(
                tick = raw.tick,
                lane = lane,
                width = raw.value[1].digitToInt(36),
                type = raw.value[0].digitToInt(36),
            )
        }
    }

    private fun toRaws(
        header: String,
        data: String,
        measureOffset: Int,
        toTick: (measure: Int, p: Int, q: Int) -> Double,
    ): List<RawEntry> {
        val measure = header.substring(0, 3).toInt() + measureOffset
        val compact = data.replace(" ", "")
        val pairCount = compact.length / 2
        if (pairCount == 0) return emptyList()

        val result = mutableListOf<RawEntry>()
        for (i in 0 until pairCount) {
            val token = compact.substring(i * 2, i * 2 + 2)
            if (token != "00") {
                result.add(RawEntry(tick = toTick(measure, i, pairCount), value = token))
            }
        }
        return result
    }

    private fun splitStreamIntoSlides(streamType: Int, notes: List<SusNote>): List<SusSlide> {
        val slides = mutableListOf<SusSlide>()
        var current: MutableList<SusNote>? = null
        for (note in notes.sortedBy { it.tick }) {
            if (current == null) {
                current = mutableListOf()
                slides.add(SusSlide(type = streamType, notes = current))
            }
            current.add(note)
            if (note.type == 2) {
                current = null
            }
        }
        return slides
    }

    private const val DEFAULT_TICKS_PER_BEAT = 480.0
}
