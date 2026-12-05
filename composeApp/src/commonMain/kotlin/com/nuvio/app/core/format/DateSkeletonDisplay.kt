package com.nuvio.app.core.format

// Platform date skeletons adapted from NuvioMobile PR #2889 (GPL-3.0).
internal expect fun formatDateSkeleton(isoDate: String, localeTag: String, skeleton: String): String

internal expect fun firstDayOfWeek(): Int
