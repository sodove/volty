package ru.sodovaya.volty.presentation.common

/** The original garage persisted "wheel". Both keys refer to the same artwork. */
internal fun vehicleIconKey(key: String?): String = when (key) {
    "wheel" -> "unicycle"
    "bicycle" -> "ebike"
    null -> "generic"
    else -> key
}
