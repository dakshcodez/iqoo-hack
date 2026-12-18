package com.gharparakh.voice

import java.io.File

/**
 * Loads and scores a VoiceGuide evaluation set (src/test/resources/voice/<name>.tsv).
 * The file format is described in the header of blind_v1.tsv. A row passes only when the intent,
 * the finding type(s), the room and the surface all match.
 */
object VoiceEvalSet {

    /** The app's default rooms (inspect/NewInspectionScreen), current room Living room. */
    val context = VoiceContext(
        rooms = listOf(
            RoomRef("LIV", "Living room"),
            RoomRef("KIT", "Kitchen"),
            RoomRef("BR1", "Bedroom 1"),
            RoomRef("BR2", "Bedroom 2"),
            RoomRef("BA1", "Bathroom 1"),
            RoomRef("BAL", "Balcony"),
        ),
        currentRoomCode = "LIV",
    )

    data class Row(
        val id: String,
        val lang: String,
        val utterance: String,
        val intent: String,
        val type: String,
        val room: String,
        val surface: String,
        val reason: String,
    )

    data class Outcome(val row: Row, val pass: Boolean, val intentPass: Boolean, val got: String)

    fun load(name: String): List<Row> {
        val stream = javaClass.classLoader!!.getResourceAsStream("voice/$name.tsv")
            ?: error("voice/$name.tsv not found on the test classpath")
        return stream.bufferedReader(Charsets.UTF_8).readLines()
            .map { it.trimEnd('\r') }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .drop(1) // header
            .map { line ->
                val c = line.split('\t')
                require(c.size == 8) { "bad row (${c.size} columns): $line" }
                Row(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7])
            }
    }

    /** Every finding type the parser heard, the chosen one first. */
    private fun typesHeard(r: ParseResult): List<String> {
        val f = r.intent as? VoiceIntent.AddFinding ?: return emptyList()
        return (listOf(f.type) + r.alsoHeard).map { it.wireName }.distinct()
    }

    private fun intentName(i: VoiceIntent?): String = i?.toJson()?.intent ?: "none"

    fun score(row: Row, parser: KeywordParser, ctx: VoiceContext = context): Outcome {
        val r = parser.parseNow(row.utterance, ctx)
        val got = r.intent?.let { "$it alsoHeard=${r.alsoHeard}" } ?: "none(${r.reason})"
        val intentPass = intentName(r.intent) == row.intent
        val pass = intentPass && when (row.intent) {
            "none" -> row.reason == "*" || r.reason?.name == row.reason
            "set_room" -> (r.intent as VoiceIntent.SetRoom).roomCode == row.room
            "add_finding" -> {
                val f = r.intent as VoiceIntent.AddFinding
                val expectedTypes = row.type.split('+')
                val typeOk = if (expectedTypes.size > 1) typesHeard(r).toSet() == expectedTypes.toSet()
                else f.type.wireName == row.type
                val roomOk = if (row.room == "-") f.roomCode == null else f.roomCode == row.room
                val surfaceOk = when (row.surface) {
                    "*" -> true
                    "-" -> f.surface == null
                    else -> f.surface == row.surface
                }
                typeOk && roomOk && surfaceOk
            }
            else -> true
        }
        return Outcome(row, pass, intentPass, got)
    }

    /** One line per group: passes / rows. */
    fun summary(name: String, outcomes: List<Outcome>): String = buildString {
        fun line(label: String, os: List<Outcome>) {
            appendLine("  %-26s %3d / %3d exact, %3d / %3d intent".format(label, os.count { it.pass }, os.size, os.count { it.intentPass }, os.size))
        }
        appendLine("$name: ${outcomes.count { it.pass }} / ${outcomes.size} exact")
        line("all", outcomes)
        outcomes.groupBy { it.row.lang }.toSortedMap().forEach { (k, v) -> line("lang $k", v) }
        outcomes.groupBy { it.row.intent }.toSortedMap().forEach { (k, v) -> line("intent $k", v) }
    }

    fun write(name: String, text: String) {
        val dir = File("build/voice-eval").apply { mkdirs() }
        File(dir, "$name.txt").writeText(text)
        println(text)
    }
}
