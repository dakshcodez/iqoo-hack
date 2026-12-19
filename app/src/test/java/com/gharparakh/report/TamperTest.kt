package com.gharparakh.report

import org.junit.Assert.assertEquals
import org.junit.Test

class TamperTest {
    private val json = """{
  "schema": 1,
  "inspection": {
    "flatLabel": "Tower B, 1204",
    "startedAt": "2026-12-19T10:00:00+05:30"
  }
}"""

    @Test
    fun theSnippetShowsTheChangedCharacterInPlaceOnOneLine() {
        val edit = Tamper.changeOneCharacter(json.toByteArray())!!
        assertEquals('T', edit.before)
        assertEquals('U', edit.after)
        assertEquals('U', edit.reportBytes.decodeToString()[edit.index])

        val s = Tamper.snippet(edit, radius = 14)
        assertEquals("\"flatLabel\": \"", s.prefix)
        assertEquals("ower B, 1204\",", s.suffix.take(14))
        assertEquals(false, (s.prefix + s.suffix).contains('\n'))
    }

    @Test
    fun aChangeNearTheStartOrEndKeepsWhatExists() {
        val edit = Tamper.Edit("ab".toByteArray(), "x", 'a', 'b', 0)
        val s = Tamper.snippet(edit, radius = 5)
        assertEquals("", s.prefix)
        assertEquals("b", s.suffix)
    }
}
