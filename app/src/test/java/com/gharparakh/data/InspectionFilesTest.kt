package com.gharparakh.data

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InspectionFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun names(root: File, files: List<File>) = files.map { it.relativeTo(root.canonicalFile).invariantSeparatorsPath }.toSet()

    @Test
    fun anInspectionsFolderAndEachBundleWithItsPdfAreDeleted() {
        val root = tmp.newFolder("files")
        val files = InspectionFiles.toDelete(root, "abc-123", listOf("reports/GharParakh-20261219-2043-abc-.gpr"))
        assertEquals(
            setOf("inspections/abc-123", "reports/GharParakh-20261219-2043-abc-.gpr", "reports/GharParakh-20261219-2043-abc-.pdf"),
            names(root, files),
        )
    }

    @Test
    fun aDraftWithNoReportOnlyLosesItsOwnFolder() {
        val root = tmp.newFolder("files")
        assertEquals(setOf("inspections/abc-123"), names(root, InspectionFiles.toDelete(root, "abc-123", emptyList())))
    }

    @Test
    fun nothingOutsideTheFilesFolderOrTheFolderItselfIsEverDeleted() {
        val root = tmp.newFolder("files")
        assertEquals(emptySet<String>(), names(root, InspectionFiles.toDelete(root, "..", listOf("../outside.gpr", "", "reports/../../x.gpr"))))
        assertEquals(emptySet<String>(), names(root, InspectionFiles.toDelete(root, "a/../..", emptyList())))
        assertEquals(emptySet<String>(), names(root, InspectionFiles.toDelete(root, "", emptyList())))
    }
}
