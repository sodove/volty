package ru.sodovaya.volty.presentation.picker

import kotlin.random.Random
import ru.sodovaya.volty.domain.model.VehicleType

internal enum class GarageScene {
    SUNSET, SKYLINE, MEADOW, AURORA, CANYON, VIADUCT,
    LAKE, LIGHTHOUSE, FJORD,
}

private val waterScenes = listOf(GarageScene.LAKE, GarageScene.LIGHTHOUSE, GarageScene.FJORD)
private val landScenes = GarageScene.entries - waterScenes.toSet()

/**
 * The garage has one hero. Advance once when the screen enters composition, never when
 * a scan updates it or the lazy list recreates the card. Start at a random slot on cold launch.
 */
internal object GarageVisits {
    private var next = Random.nextInt().toLong()

    // Called on the UI thread.
    fun open(): Long = next++
}

/** Shuffle independently for each vehicle and visit every scene before reusing one. */
internal fun garageScene(id: String, type: VehicleType, visit: Long): GarageScene {
    val scenes = if (type == VehicleType.BOAT) waterScenes else landScenes
    val order = scenes.shuffled(Random(id.hashCode() xor type.iconKey.hashCode()))
    return order[visit.mod(order.size)]
}
