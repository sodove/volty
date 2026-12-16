package ru.sodovaya.volty.domain.model

/** The rider's choice of vehicle body. Controller capabilities and device wiring are independent. */
enum class VehicleType(val iconKey: String) {
    UNICYCLE("unicycle"),
    SCOOTER("scooter"),
    BICYCLE("ebike"),
    MOTORCYCLE("moto"),
    SKATEBOARD("skateboard"),
    CAR("ev"),
    BOAT("boat"),
    MOTORHOME("rv"),
    SOLAR("solar"),
    OTHER("generic");

    companion object {
        /** Before schema 31 the rider could choose only artwork. Preserve both generations of keys. */
        fun fromLegacyIcon(key: String): VehicleType = when (key) {
            "wheel" -> UNICYCLE
            "bicycle" -> BICYCLE
            else -> entries.firstOrNull { it.iconKey == key } ?: OTHER
        }
    }
}
