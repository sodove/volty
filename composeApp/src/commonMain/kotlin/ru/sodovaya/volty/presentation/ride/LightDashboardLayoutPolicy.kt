package ru.sodovaya.volty.presentation.ride

/** Use the available content bounds so system bars and window resizing are accounted for. */
internal fun lightDashboardShortLandscape(widthDp: Float, heightDp: Float): Boolean =
    widthDp >= 600f && heightDp <= 480f && widthDp > heightDp * 1.25f

/** Give labels a second row when the available width cannot comfortably fit enlarged text. */
internal fun lightTelemetryColumns(widthDp: Float, fontScale: Float): Int =
    if (widthDp < 360f * fontScale.coerceAtLeast(1f)) 2 else 4
