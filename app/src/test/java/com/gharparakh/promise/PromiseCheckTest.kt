package com.gharparakh.promise

import com.gharparakh.data.PromiseRequirement
import com.gharparakh.promise.android.ApplianceLabelParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class PromiseCheckTest {

    @Test
    fun deterministicExtractorParsesIndianBuilderSpecifications() {
        val rooms = listOf("Living room", "Kitchen", "Bedroom 1", "Bathroom 1", "Balcony")
        val specs = SpecExtractor.extractDeterministic(SpecExtractor.SAMPLE_INDIAN_BUILDER_SPEC, rooms)
        assertTrue(specs.isNotEmpty())

        val kitchen = specs.first { it.room == "Kitchen" }
        val sink = kitchen.requirements.first { it.item == "Sink" }
        assertEquals(1, sink.quantity)
        assertEquals("Stainless steel", sink.material)
        assertTrue(sink.brand!!.contains("Carysil"))

        val points = kitchen.requirements.first { it.item == "Electrical points" }
        assertEquals(4, points.quantity)
        assertTrue(points.brand!!.contains("Havells"))
        // The dado tiles share a sentence with the points but not their material or height.
        assertEquals(null, points.material)
        assertEquals(null, points.installationRequirement)
        val dado = kitchen.requirements.first { it.item == "Wall dado tiles" }
        assertEquals("2 ft dado height", dado.installationRequirement)
        assertEquals(null, dado.brand)

        // Two names for the same item in one clause stay one requirement.
        val bath = specs.first { it.room.startsWith("Bathroom") }
        assertEquals(1, bath.requirements.count { it.item == "Tap / CP fittings" })

        val living = specs.first { it.room == "Living room" }
        val tiles = living.requirements.first { it.item == "Flooring tiles" }
        assertEquals("800x800 mm", tiles.dimensions)
        assertEquals("Double-charged", tiles.finish)
    }

    @Test
    fun llmJsonValidatorStripsHallucinatedSpecificationsNotInDocument() {
        val sourceText = "Kitchen: 1 stainless steel sink and 1 exhaust fan."
        val hallucinatedLlmReply = """
            [
              {
                "room": "Kitchen",
                "requirements": [
                  {
                    "item": "Sink",
                    "quantity": 1,
                    "brand": "Kohler",
                    "material": "Stainless steel",
                    "dimensions": "900x600 mm"
                  },
                  {
                    "item": "Dishwasher",
                    "quantity": 1,
                    "brand": "Bosch"
                  }
                ]
              }
            ]
        """.trimIndent()

        val validated = SpecExtractor.parseAndValidateLlmJson(hallucinatedLlmReply, sourceText)
        assertEquals(1, validated.size)
        val reqs = validated.first().requirements
        // "Dishwasher" is rejected completely because it never appeared in sourceText
        assertEquals(1, reqs.size)
        assertEquals("Sink", reqs.first().item)
        assertEquals(1, reqs.first().quantity)
        assertEquals("Stainless steel", reqs.first().material?.replaceFirstChar { it.uppercase() })
        // Hallucinated brand "Kohler" and dimension "900x600 mm" are stripped!
        assertNull(reqs.first().brand)
        assertNull(reqs.first().dimensions)
    }

    @Test
    fun comparatorEnforcesFourStatesAndMaterialHonestyRules() {
        // 1. 1 ceiling fan -> 1 detected -> MATCHED
        val fanReq = PromiseRequirement(
            id = "r1", inspectionId = "i1", roomName = "Bedroom 1",
            itemName = "Ceiling fan", expectedQuantity = 1,
        )
        val fanVerdict = PromiseComparator.compare(fanReq, PropertyObservation(itemPresent = true, observedQuantity = 1))
        assertEquals(PromiseStatus.MATCHED, fanVerdict.status)

        // 2. Branded tap -> Brand unreadable -> REQUIRES_MANUAL_VERIFICATION
        val tapReq = PromiseRequirement(
            id = "r2", inspectionId = "i1", roomName = "Bathroom 1",
            itemName = "Tap / CP fittings", expectedBrand = "Jaquar / Hindware",
        )
        val unreadableBrand = PromiseComparator.compare(tapReq, PropertyObservation(itemPresent = true, observedQuantity = 1, ocrText = ""))
        assertEquals(PromiseStatus.REQUIRES_MANUAL_VERIFICATION, unreadableBrand.status)

        // Brand mismatch (OCR reads Cera when Jaquar / Hindware promised) -> POSSIBLE_MISMATCH
        val wrongBrand = PromiseComparator.compare(tapReq, PropertyObservation(itemPresent = true, observedQuantity = 1, ocrText = "CERA Faucets"))
        assertEquals(PromiseStatus.POSSIBLE_MISMATCH, wrongBrand.status)

        // Brand OCR matches Jaquar -> MATCHED
        val rightBrand = PromiseComparator.compare(tapReq, PropertyObservation(itemPresent = true, observedQuantity = 1, ocrText = "JAQUAR Continental"))
        assertEquals(PromiseStatus.MATCHED, rightBrand.status)

        // 3. 4 electrical points -> 3 observed -> POSSIBLE_MISMATCH
        val elecReq = PromiseRequirement(
            id = "r3", inspectionId = "i1", roomName = "Kitchen",
            itemName = "Electrical points", expectedQuantity = 4,
        )
        val shortfall = PromiseComparator.compare(elecReq, PropertyObservation(itemPresent = true, observedQuantity = 3))
        assertEquals(PromiseStatus.POSSIBLE_MISMATCH, shortfall.status)

        // Missing item -> MISSING
        val missing = PromiseComparator.compare(elecReq, PropertyObservation(itemPresent = false, observedQuantity = 0))
        assertEquals(PromiseStatus.MISSING, missing.status)

        // 4. Granite countertop -> camera sees it, material unverified -> REQUIRES_MANUAL_VERIFICATION
        val graniteReq = PromiseRequirement(
            id = "r4", inspectionId = "i1", roomName = "Kitchen",
            itemName = "Countertop", expectedMaterial = "Granite",
        )
        val visualOnly = PromiseComparator.compare(graniteReq, PropertyObservation(itemPresent = true, observedQuantity = 1, userConfirmedMaterial = false))
        assertEquals(PromiseStatus.REQUIRES_MANUAL_VERIFICATION, visualOnly.status)

        // Once user physically verifies material -> MATCHED
        val userConfirmed = PromiseComparator.compare(graniteReq, PropertyObservation(itemPresent = true, observedQuantity = 1, userConfirmedMaterial = true))
        assertEquals(PromiseStatus.MATCHED, userConfirmed.status)
    }

    @Test
    fun pdfStreamExtractorReadsFlateEncodedTextStreams() {
        val btStream = "BT /F1 12 Tf 72 720 Td (Kitchen: 1 Stainless Steel Sink) Tj T* [(4 Electrical) -200 (Points)] TJ ET"
        val deflater = Deflater()
        deflater.setInput(btStream.toByteArray(Charsets.ISO_8859_1))
        deflater.finish()
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            bos.write(buf, 0, n)
        }
        deflater.end()

        val header = "%PDF-1.4\n1 0 obj\n<< /Length ${bos.size()} /Filter /FlateDecode >>\nstream\n".toByteArray(Charsets.ISO_8859_1)
        val footer = "\nendstream\nendobj\n%%EOF".toByteArray(Charsets.ISO_8859_1)
        val pdf = header + bos.toByteArray() + footer

        val extracted = PdfStreamTextExtractor.extractText(pdf)
        assertTrue("extracted=$extracted", extracted.contains("Kitchen: 1 Stainless Steel Sink"))
        assertTrue("extracted=$extracted", extracted.contains("4 Electrical Points"))
    }

    @Test
    fun applianceLabelParserExtractsBrandModelAndSerial() {
        val ocr = """
            HAVELLS INDIA LTD
            Model No: FHSV5STWHN12
            S/N: HV20260918442
            230V ~ 50Hz
        """.trimIndent()
        val parsed = ApplianceLabelParser.parse(ocr)
        assertEquals("Havells", parsed.brand)
        assertEquals("FHSV5STWHN12", parsed.modelNumber)
        assertEquals("HV20260918442", parsed.serialNumber)
    }
}
