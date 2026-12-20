package com.gharparakh.ui.home

import com.gharparakh.data.Finding
import com.gharparakh.data.FindingWithEvidence
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Inspection
import com.gharparakh.data.PromiseRequirement
import com.gharparakh.data.Severity
import com.gharparakh.data.TileInspectionCell
import com.gharparakh.inspect.SpatialTimelineBuilder

/**
 * The home screen's summary of the inspection in progress. Every number is a count of what is in
 * the database; nothing is estimated.
 */
data class ActiveInspection(
    val inspection: Inspection,
    val roomsTotal: Int,
    /** Rooms at 100 % on the room completion measure ([SpatialTimelineBuilder.computeRoomCompletions]). */
    val roomsComplete: Int,
    /** Mean room completion, 0 to 100. */
    val progressPercent: Int,
    val findings: Int,
    val highSeverity: Int,
    /** Checks started but not settled: untested fixtures, promises awaiting manual verification, uncertain tiles. */
    val pendingChecks: Int,
    /** The room that most needs work, for the shortcuts that need a room. */
    val focusRoomId: String?,
    val focusRoomName: String?,
    val lastActivityAt: Long?,
)

object HomeDashboard {
    fun compute(
        inspection: Inspection,
        rooms: List<FlatRoom>,
        findings: List<Finding>,
        tiles: List<TileInspectionCell>,
        promises: List<PromiseRequirement>,
        fixtures: List<FixtureCommissionCheck>,
    ): ActiveInspection {
        val completions = SpatialTimelineBuilder.computeRoomCompletions(
            rooms,
            findings.map { FindingWithEvidence(it, emptyList(), emptyList()) },
            tiles,
            fixtures,
            promises,
        )
        val focus = completions.minByOrNull { it.completionPercent }
        val pending = fixtures.count { it.status == "UNTESTED" } +
            promises.count { it.status == "REQUIRES_MANUAL_VERIFICATION" } +
            tiles.count { it.verdict == "UNCERTAIN" }
        val last = listOfNotNull(
            findings.maxOfOrNull { it.createdAt },
            tiles.maxOfOrNull { it.updatedAt }?.takeIf { it > 0 },
            promises.maxOfOrNull { it.updatedAt }?.takeIf { it > 0 },
            fixtures.maxOfOrNull { it.updatedAt }?.takeIf { it > 0 },
        ).maxOrNull()
        return ActiveInspection(
            inspection = inspection,
            roomsTotal = rooms.size,
            roomsComplete = completions.count { it.completionPercent >= 100 },
            progressPercent = if (completions.isEmpty()) 0 else completions.sumOf { it.completionPercent } / completions.size,
            findings = findings.size,
            highSeverity = findings.count { it.severity == Severity.HIGH },
            pendingChecks = pending,
            focusRoomId = focus?.roomId,
            focusRoomName = focus?.roomName,
            lastActivityAt = last,
        )
    }
}
