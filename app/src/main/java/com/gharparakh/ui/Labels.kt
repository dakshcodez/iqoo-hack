package com.gharparakh.ui

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Balcony
import androidx.compose.material.icons.outlined.Bathtub
import androidx.compose.material.icons.outlined.Bed
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FormatPaint
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.Kitchen
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.Weekend
import androidx.compose.ui.graphics.vector.ImageVector
import com.gharparakh.R
import com.gharparakh.data.FindingType
import com.gharparakh.data.Severity

@StringRes
fun FindingType.labelRes(): Int = when (this) {
    FindingType.CRACK -> R.string.finding_crack
    FindingType.HOLLOW_TILE -> R.string.finding_hollow_tile
    FindingType.DAMP_PATCH -> R.string.finding_damp_patch
    FindingType.UNEVEN_SURFACE -> R.string.finding_uneven_surface
    FindingType.FINISH_DEFECT -> R.string.finding_finish_defect
    FindingType.OTHER -> R.string.finding_other
}

fun FindingType.icon(): ImageVector = when (this) {
    FindingType.CRACK -> Icons.Outlined.Bolt
    FindingType.HOLLOW_TILE -> Icons.Outlined.GridView
    FindingType.DAMP_PATCH -> Icons.Outlined.WaterDrop
    FindingType.UNEVEN_SURFACE -> Icons.Outlined.Straighten
    FindingType.FINISH_DEFECT -> Icons.Outlined.FormatPaint
    FindingType.OTHER -> Icons.Outlined.ReportProblem
}

@StringRes
fun Severity.labelRes(): Int = when (this) {
    Severity.LOW -> R.string.severity_low
    Severity.MEDIUM -> R.string.severity_medium
    Severity.HIGH -> R.string.severity_high
}

/** Icon for a room, from its tag code (see inspect/NewInspectionScreen DEFAULT_ROOMS). */
fun roomIcon(code: String): ImageVector = when {
    code.startsWith("LIV") -> Icons.Outlined.Weekend
    code.startsWith("KIT") -> Icons.Outlined.Kitchen
    code.startsWith("BR") -> Icons.Outlined.Bed
    code.startsWith("BA") && !code.startsWith("BAL") -> Icons.Outlined.Bathtub
    code.startsWith("BAL") -> Icons.Outlined.Balcony
    else -> Icons.Outlined.MeetingRoom
}
