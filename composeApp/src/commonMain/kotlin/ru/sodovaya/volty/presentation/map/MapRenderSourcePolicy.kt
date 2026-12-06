package ru.sodovaya.volty.presentation.map

import ru.sodovaya.volty.domain.navigation.offline.OfflineMapStyleVariant

/** The canonical OFM URL also identifies the native offline pack for this theme. */
object MapRenderSourcePolicy {
    fun styleUrl(darkTheme: Boolean): String =
        OfflineMapStyleVariant.forTheme(darkTheme).ofmStyleUrl

    internal fun proxyStyleUrl(darkTheme: Boolean): String =
        "https://volty.sodove.ru/ofm/styles/" + OfflineMapStyleVariant.forTheme(darkTheme).name.lowercase()
}

internal data class LegacyBuildingLayerDefinition(
    val id: String,
    val sourceId: String,
    val sourceLayer: String,
    val heightProperty: String,
    val baseProperty: String,
    val color: String,
    val opacity: Float,
    val minZoom: Float,
)

internal object LegacyBuildingLayerPolicy {
    private const val LAYER_ID = "volty-buildings-3d"

    /** The renderer supplies an append operation, so all original OFM layers keep their order. */
    fun appendIfMissing(
        existingLayerIds: List<String>,
        darkTheme: Boolean,
        appendLayer: (LegacyBuildingLayerDefinition) -> Unit,
    ) {
        if (LAYER_ID in existingLayerIds) return
        appendLayer(
            LegacyBuildingLayerDefinition(
                id = LAYER_ID,
                sourceId = "openmaptiles",
                sourceLayer = "building",
                heightProperty = "render_height",
                baseProperty = "render_min_height",
                color = if (darkTheme) "#31424B" else "#D5DCE0",
                // Dark 3D buildings read washed and see-through at 0.82: +0.09 (owner feedback 2026-11-04).
                opacity = if (darkTheme) 0.91f else 0.82f,
                minZoom = 13f,
            ),
        )
    }
}
