package com.gharparakh.ui

import androidx.annotation.StringRes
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

@StringRes
fun Severity.labelRes(): Int = when (this) {
    Severity.LOW -> R.string.severity_low
    Severity.MEDIUM -> R.string.severity_medium
    Severity.HIGH -> R.string.severity_high
}
