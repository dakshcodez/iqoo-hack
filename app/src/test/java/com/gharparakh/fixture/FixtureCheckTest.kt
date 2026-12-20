package com.gharparakh.fixture

import com.gharparakh.data.FindingType
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.PromiseRequirement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixtureCheckTest {

    @Test
    fun electricalSafetyRuleExplicitlyForbidsOpeningPanelsOrTouchingWiring() {
        val rule = FixtureCommissioningLogic.ELECTRICAL_SAFETY_RULE.lowercase()
        assertTrue(rule.contains("never open electrical panels"))
        assertTrue(rule.contains("exposed wiring"))
    }

    @Test
    fun roomTemplatesCoverElectricalDoorPlumbingAndAppliancesAndLinkPromises() {
        val promises = listOf(
            PromiseRequirement(
                id = "p1", inspectionId = "i1", roomId = "r1", roomName = "Kitchen",
                itemName = "Electrical points", expectedQuantity = 4, expectedBrand = "Havells",
            ),
            PromiseRequirement(
                id = "p2", inspectionId = "i1", roomId = "r1", roomName = "Kitchen",
                itemName = "Sink", expectedQuantity = 1, expectedMaterial = "Stainless steel",
            ),
        )
        val checks = FixtureCommissioningLogic.defaultChecksForRoom("i1", "r1", "KIT", promises)
        val categories = checks.map { it.category }.toSet()
        assertTrue(categories.contains(FixtureCategory.ELECTRICAL.name))
        assertTrue(categories.contains(FixtureCategory.DOOR_WINDOW.name))
        assertTrue(categories.contains(FixtureCategory.PLUMBING.name))
        assertTrue(categories.contains(FixtureCategory.APPLIANCE.name))

        val elec = checks.first { it.category == FixtureCategory.ELECTRICAL.name }
        assertTrue(elec.promisedSpec!!.contains("Havells"))
    }

    @Test
    fun aMainDoorIsComparedWithTheMainDoorPromiseNotAnInternalDoor() {
        fun promise(id: String, item: String, brand: String? = null) = PromiseRequirement(
            id = id, inspectionId = "i1", roomId = "r1", roomName = "Living room", itemName = item, expectedBrand = brand,
        )
        // Extraction order puts the internal door's Godrej latch first in this room.
        val promises = listOf(promise("p1", "Internal door", "Godrej"), promise("p2", "Main entrance door"))
        val checks = FixtureCommissioningLogic.defaultChecksForRoom("i1", "r1", "LIV", promises)
        assertEquals("Main entrance door", checks.first { it.fixtureName.contains("entrance") }.promisedSpec)

        assertEquals(
            "Internal door [Godrej]",
            FixtureCommissioningLogic.promisedSpecFor(FixtureCategory.DOOR_WINDOW, "Room door, hinges & latch", promises),
        )
        // No internal door promise: a room door is left unlinked rather than given the main door's.
        assertEquals(
            null,
            FixtureCommissioningLogic.promisedSpecFor(FixtureCategory.DOOR_WINDOW, "Room door, hinges & latch", listOf(promise("p2", "Main entrance door"))),
        )
    }

    @Test
    fun findingTriggerDetectsShortfallMalfunctionAndBrandMismatch() {
        val okSwitch = FixtureCommissionCheck(
            id = "f1", inspectionId = "i1", roomId = "r1", category = FixtureCategory.ELECTRICAL.name,
            fixtureName = "Switchboard", totalPoints = 4, workingPoints = 4, status = FixtureOpStatus.WORKING.name,
            promisedSpec = "4x Electrical points [Havells / Legrand]", brand = "Havells",
        )
        assertFalse(FixtureCommissioningLogic.shouldCreateFinding(okSwitch))

        val deadPoint = okSwitch.copy(workingPoints = 3)
        assertTrue(FixtureCommissioningLogic.shouldCreateFinding(deadPoint))

        val wrongBrandAppliance = FixtureCommissionCheck(
            id = "f2", inspectionId = "i1", roomId = "r1", category = FixtureCategory.APPLIANCE.name,
            fixtureName = "Exhaust fan", status = FixtureOpStatus.WORKING.name,
            promisedSpec = "1x Exhaust fan [Crompton]", brand = "Bajaj",
        )
        assertTrue(FixtureCommissioningLogic.shouldCreateFinding(wrongBrandAppliance))

        val leakPlumbing = FixtureCommissionCheck(
            id = "f3", inspectionId = "i1", roomId = "r1", category = FixtureCategory.PLUMBING.name,
            fixtureName = "Basin P-trap", status = FixtureOpStatus.NOT_WORKING.name,
            notes = "Visible water leakage under sink",
        )
        assertTrue(FixtureCommissioningLogic.shouldCreateFinding(leakPlumbing))
        assertEquals(FindingType.DAMP_PATCH, FixtureCommissioningLogic.findingTypeFor(leakPlumbing))
    }

    @Test
    fun switchboardImageCueRecognizesRatingAndSocketContrast() {
        val w = 80
        val h = 60
        val luma = IntArray(w * h) { 180 }
        // Draw dark pin holes inside the switchboard area
        for (i in 0 until 12) {
            val x = 20 + (i % 4) * 8
            val y = 18 + (i / 4) * 8
            luma[y * w + x] = 20
        }
        val cue = FixtureCommissioningLogic.analyzeSwitchboardImage(luma, w, h, "16A 240V", "Legrand")
        assertTrue(cue.likelySwitchboard)
        assertEquals("Legrand", cue.detectedBrand)
        assertTrue(cue.ratingTokens.contains("16A"))
    }
}
