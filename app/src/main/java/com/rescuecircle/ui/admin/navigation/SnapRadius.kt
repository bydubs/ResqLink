package com.rescuecircle.ui.admin.navigation

private const val SNAP_M = 25.0
private const val MIN_SNAP_M = 8.0

/**
 * How far from the road route the responder's pin still sits on it: the fix's own error ([accuracyM], null when unknown), between
 * 8 and 25 m, so a driver who leaves the road is shown leaving it.
 */
internal fun snapRadiusM(accuracyM: Float?): Double = accuracyM?.toDouble()?.coerceIn(MIN_SNAP_M, SNAP_M) ?: SNAP_M
