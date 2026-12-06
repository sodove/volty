package ru.sodovaya.volty.data.bms

import ru.sodovaya.volty.domain.model.BmsType
import ru.sodovaya.volty.domain.model.ControllerType

object BmsTypeDetector {
    private val svWheelName = Regex("^(?:SV[ _-]*Wheel|SmirnoV|Alexovik)(?=$|[ _-]|[0-9])", RegexOption.IGNORE_CASE)

    /**
     * Heuristic detection of BMS type. Name prefix is the primary, high-confidence
     * signal. When the name doesn't match a known prefix (e.g. the "DB…" stock BMS
     * on a Syccyba Goliath), we fall back to a service UUID only for short codes
     * unique enough to be worth the false-positive risk:
     *   - 0xFF00 → JBD   (unique to JBD; rarely used by generic gadgets)
     *
     * 0xFFE0 is shared by JK, ANT, and wheel peripherals, so it cannot establish
     * a BMS type by itself. 0xFFF0 (Daly) is also intentionally not a fallback:
     * DJI cameras and headphones advertise it, so Daly requires a name match.
     */
    fun detect(name: String?, serviceUuids: List<String>): BmsType? =
        if (name.isSvWheelName()) null else nameMatch(name) ?: serviceMatch(serviceUuids)

    /** Short service codes worth using as a fallback signal (see [detect]). */
    private val fallbackServiceShorts = mapOf(
        "ff00" to BmsType.JBD_BMS
    )

    private fun serviceMatch(serviceUuids: List<String>): BmsType? {
        for (uuid in serviceUuids) {
            val lower = uuid.lowercase()
            if (lower.length < 8) continue
            // 128-bit Bluetooth base UUIDs carry the 16-bit short code at chars 4..7
            // ("0000ffe0-0000-1000-8000-00805f9b34fb").
            fallbackServiceShorts[lower.substring(4, 8)]?.let { return it }
        }
        return null
    }

    private fun nameMatch(name: String?): BmsType? {
        if (name.isNullOrEmpty()) return null
        return when {
            name.startsWith("JK_", ignoreCase = true) || name.startsWith("JK-", ignoreCase = true) -> BmsType.JK_BMS
            name.startsWith("xiaoxiang", ignoreCase = true) ||
                name.startsWith("JBD", ignoreCase = true) ||
                // JBD factory names look like "SP04S001" / "SP15S0001" — require a
                // digit after "SP" so generic gadgets ("Speaker", "SPORT-CAM") don't
                // get misdetected as a battery.
                (name.length > 2 && name.startsWith("SP", ignoreCase = true) && name[2].isDigit()) -> BmsType.JBD_BMS
            name.startsWith("ANT", ignoreCase = true) -> BmsType.ANT_BMS
            name.startsWith("DL-", ignoreCase = true) ||
                name.startsWith("Daly", ignoreCase = true) -> BmsType.DALY_BMS
            // Begode / Gotway wheels advertise a model-family name, e.g.
            // "GotWay_75042" (ET Max), "EXN-…", "MTEN3", "Master", "T4".
            // The wheel also exposes FFE0, which is deliberately not enough to
            // identify a standalone BMS and is not used as a fallback here.
            name.startsWith("GotWay", ignoreCase = true) ||
                name.startsWith("Begode", ignoreCase = true) ||
                name.startsWith("GW", ignoreCase = true) ||
                name.startsWith("EX", ignoreCase = true) ||
                name.startsWith("MTEN", ignoreCase = true) ||
                name.startsWith("Master", ignoreCase = true) ||
                name.startsWith("T4", ignoreCase = true) -> BmsType.BEGODE
            else -> null
        }
    }

    /**
     * Controller detection, deliberately separate from [detect]: a controller is
     * not a BMS, and the Nordic UART service is generic enough (any nRF-based
     * gadget exposes it) that this is a CANDIDATE signal only — the picker
     * confirms it by a successful GET_VALUES_SETUP handshake. Kept out of
     * [detect] so no battery flow can ever be handed a controller type.
     */
    fun detectController(name: String?, serviceUuids: List<String>): ControllerType? {
        // FFE0 and 55 AA are shared with Begode. Only a positive SV name can propose this type.
        if (name.isSvWheelName()) return ControllerType.SV_WHEEL
        // A device that already looks like a known BMS is never a controller.
        // This guard must win over controller-family substrings: a VESC retrofit
        // renamed into a Begode wheel (e.g. "GW-VESC") matches both the BMS
        // prefix and the controller substring.
        // Check strong controller-family names before any service-only BMS
        // fallback, so a controller name still wins if it advertises a generic
        // service UUID also used by a BMS.
        controllerNameMatch(name, serviceUuids)?.let {
            if (nameMatch(name) == null) return it
        }
        if (detect(name, serviceUuids) != null) return null
        controllerNameMatch(name, serviceUuids)?.let { return it }
        val hasNus = serviceUuids.any { it.equals(VescProtocol.NUS_SERVICE, ignoreCase = true) }
        return if (hasNus) ControllerType.VESC else null
    }

    private fun controllerNameMatch(name: String?, serviceUuids: List<String>): ControllerType? {
        if (name.isNullOrEmpty()) return null
        return when {
            matchesSerialName(name, "LK") -> ControllerType.VETERAN
            matchesSerialName(name, "NF") -> ControllerType.NOSFET
            name.contains("VESC", ignoreCase = true) ||
                name.startsWith("uBox", ignoreCase = true) ||
                name.startsWith("ubox", ignoreCase = true) -> ControllerType.VESC
            name.contains("Ninebot", ignoreCase = true) ||
                name.contains("Segway", ignoreCase = true) -> {
                if (serviceUuids.any { it.contains("6e400001", ignoreCase = true) }) {
                    ControllerType.NINEBOT
                } else {
                    ControllerType.NINEBOT_LEGACY
                }
            }
            name.contains("KingSong", ignoreCase = true) ||
                name.startsWith("KS-", ignoreCase = true) ||
                name.startsWith("KS_", ignoreCase = true) -> ControllerType.KINGSONG
            name.contains("InMotion", ignoreCase = true) ||
                name.startsWith("V8", ignoreCase = true) ||
                name.startsWith("V10", ignoreCase = true) ||
                name.startsWith("V11", ignoreCase = true) ||
                name.startsWith("V12", ignoreCase = true) ||
                name.startsWith("V13", ignoreCase = true) -> ControllerType.INMOTION
            name.contains("Nosfet", ignoreCase = true) -> ControllerType.NOSFET
            name.contains("Veteran", ignoreCase = true) ||
                name.contains("Leaperkim", ignoreCase = true) ||
                name.contains("Sherman", ignoreCase = true) ||
                name.contains("Abrams", ignoreCase = true) ||
                name.contains("Lynx", ignoreCase = true) ||
                name.contains("Patton", ignoreCase = true) -> ControllerType.VETERAN
            // Kelly's Nordic-UART module is shared with generic NUS devices,
            // so only its observed product-family names are enough to propose
            // Kelly. A service UUID alone remains the conservative VESC
            // candidate handled by detectController.
            name.startsWith("Kelly", ignoreCase = true) ||
                name.startsWith("KLS", ignoreCase = true) ||
                name.startsWith("KBLS", ignoreCase = true) -> ControllerType.KELLY
            else -> null
        }
    }

    private fun matchesSerialName(name: String, prefix: String): Boolean =
        name.length > prefix.length &&
            name.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true) &&
            name.substring(prefix.length).all { it in '0'..'9' }

    private fun String?.isSvWheelName(): Boolean = this != null && svWheelName.containsMatchIn(trim())
}
