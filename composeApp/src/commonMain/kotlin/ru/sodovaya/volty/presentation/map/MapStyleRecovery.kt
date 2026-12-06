package ru.sodovaya.volty.presentation.map

import kotlinx.coroutines.withTimeoutOrNull

/** Keep the canonical SDK lookup first, then try the optional online proxy and the bundled style. */
internal suspend fun <T : Any> loadMapStyleWithFallback(
    timeoutMillis: Long = 10_000L,
    proxyTimeoutMillis: Long = 6_000L,
    remote: suspend () -> T,
    proxy: suspend () -> T? = { null },
    bundled: suspend () -> T,
): T = withTimeoutOrNull(timeoutMillis) { remote() }
    ?: withTimeoutOrNull(proxyTimeoutMillis) { proxy() }
    ?: bundled()
