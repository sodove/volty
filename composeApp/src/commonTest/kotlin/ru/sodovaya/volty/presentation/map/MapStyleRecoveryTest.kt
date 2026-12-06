package ru.sodovaya.volty.presentation.map

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

@OptIn(ExperimentalCoroutinesApi::class)
class MapStyleRecoveryTest {
    @Test
    fun usesBundledStyleAfterRemoteTimeout() = runTest {
        val requests = mutableListOf<String>()
        val style = loadMapStyleWithFallback(
            timeoutMillis = 100,
            remote = { requests += "remote"; awaitCancellation() },
            bundled = { requests += "bundled"; "local style" },
        )
        assertEquals("local style", style)
        assertEquals(listOf("remote", "bundled"), requests)
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test
    fun keepsRemoteStyleWhenItLoadsBeforeTimeout() = runTest {
        val style = loadMapStyleWithFallback(
            remote = { "remote style" },
            proxy = { fail("A loaded direct style needs no proxy") },
            bundled = { fail("A loaded remote style needs no fallback") },
        )
        assertEquals("remote style", style)
    }

    @Test
    fun cancellingAnOldRequestDoesNotStartItsFallback() = runTest {
        val requests = mutableListOf<String>()
        val pending = launch {
            loadMapStyleWithFallback(
                remote = { requests += "remote"; awaitCancellation() },
                proxy = { fail("A cancelled request must not try the proxy") },
                bundled = { requests += "bundled"; "local style" },
            )
        }
        runCurrent()
        pending.cancelAndJoin()
        assertEquals(listOf("remote"), requests)
    }

    @Test
    fun usesVoltyProxyAfterDirectTimeout() = runTest {
        val style = loadMapStyleWithFallback(
            timeoutMillis = 100,
            remote = { awaitCancellation() },
            proxy = { "proxied style" },
            bundled = { fail("The proxy already supplied a style") },
        )
        assertEquals("proxied style", style)
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test
    fun usesBundledStyleAfterBothNetworkAttemptsTimeOut() = runTest {
        val style = loadMapStyleWithFallback(
            timeoutMillis = 100,
            proxyTimeoutMillis = 60,
            remote = { awaitCancellation() },
            proxy = { awaitCancellation() },
            bundled = { "bundled style" },
        )
        assertEquals("bundled style", style)
        assertEquals(160L, testScheduler.currentTime)
    }

    @Test
    fun skippedProxyDoesNotDelayOfflineFallback() = runTest {
        val style = loadMapStyleWithFallback(
            timeoutMillis = 100,
            remote = { awaitCancellation() },
            proxy = { null },
            bundled = { "bundled style" },
        )
        assertEquals("bundled style", style)
        assertEquals(100L, testScheduler.currentTime)
    }
}
