package ru.sodovaya.volty.presentation.picker

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import ru.sodovaya.volty.domain.model.VehicleType

class GarageSceneTest {
    private val water = setOf(GarageScene.LAKE, GarageScene.LIGHTHOUSE, GarageScene.FJORD)
    private val land = GarageScene.entries.toSet() - water

    @Test fun oneVehicleSeesEverySceneInItsPoolBeforeTheNextCycle() {
        for (type in VehicleType.entries) {
            val pool = if (type == VehicleType.BOAT) water else land
            val scenes = (0 until pool.size).map { garageScene("same", type, it.toLong()) }
            assertEquals(pool, scenes.toSet(), type.name)
            assertNotEquals(scenes.last(), garageScene("same", type, pool.size.toLong()))
        }
    }

    @Test fun selectionSurvivesRecompositionAndSwitchingBetweenVehicles() {
        val expected = garageScene("wheel", VehicleType.UNICYCLE, 20_700L)
        val others = (1..48).map { garageScene("wheel-$it", VehicleType.UNICYCLE, 20_700L) }
        assertTrue(others.any { it != expected })
        assertEquals(expected, garageScene("wheel", VehicleType.UNICYCLE, 20_700L))
    }

    @Test fun changingTheVehicleTypeSwitchesPoolsEvenWithTheSameIdAndVisit() {
        val id = "polygenelubricants" // JVM String.hashCode() == Int.MIN_VALUE
        for (visit in -7L..7L) {
            assertTrue(garageScene(id, VehicleType.BOAT, visit) in water)
            assertTrue(garageScene(id, VehicleType.CAR, visit) in land)
        }
    }

    @Test fun everyReopeningChangesThePictureEvenForASingleVehicle() {
        for (type in listOf(VehicleType.UNICYCLE, VehicleType.BOAT)) {
            val scenes = List(25) { garageScene("only", type, GarageVisits.open()) }
            assertTrue(scenes.zipWithNext().all { (previous, current) -> previous != current })
        }
    }
}
