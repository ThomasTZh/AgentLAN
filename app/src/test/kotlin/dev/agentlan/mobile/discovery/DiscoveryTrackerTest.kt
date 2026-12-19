package dev.agentlan.mobile.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the discovery reliability rules: serialized resolutions,
 * bounded transient retries, address filtering, endpoint deduplication,
 * result replacement on address change, service loss and cancellation.
 */
class DiscoveryTrackerTest {

    private fun service(
        name: String,
        port: Int = 3083,
        harness: String = "dsh",
        displayName: String? = null,
    ) = DiscoveryTracker.Service(
        serviceName = name,
        port = port,
        attributes = mapOf(
            "version" to "1".toByteArray(),
            "harness" to harness.toByteArray(),
            "name" to (displayName ?: name).toByteArray(),
        ),
    )

    private fun DiscoveryTracker.nextResolve(): DiscoveryTracker.Step.Resolve =
        pump() as DiscoveryTracker.Step.Resolve

    @Test
    fun resolutionsAreSerializedAndResultsArriveInDisplayOrder() {
        val tracker = DiscoveryTracker()
        val deskA = service("Desk A")
        val deskB = service("Desk B", port = 7691, harness = "pi")
        tracker.onServiceFound(deskB)
        tracker.onServiceFound(deskA)

        val first = tracker.nextResolve()
        assertEquals("Desk B", first.service.serviceName)
        assertEquals(1, first.attempt)
        // Only one resolution may be in flight; the next service waits.
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())

        assertEquals(
            DiscoveryTracker.ResolutionResult.ACCEPTED,
            tracker.onResolved(deskB, listOf("192.168.1.20")),
        )
        assertEquals(listOf("192.168.1.20:7691"), tracker.results().map { it.endpointKey })
        assertEquals("pi", tracker.results().single().harnessHint)

        val second = tracker.nextResolve()
        assertEquals("Desk A", second.service.serviceName)
        assertEquals(1, second.attempt)
        assertEquals(
            DiscoveryTracker.ResolutionResult.ACCEPTED,
            tracker.onResolved(deskA, listOf("192.168.1.21")),
        )
        // Results are sorted by display name.
        assertEquals(listOf("Desk A", "Desk B"), tracker.results().map { it.displayName })
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
    }

    @Test
    fun duplicateFindsAndAlreadyVisibleServicesAreIgnored() {
        val tracker = DiscoveryTracker()
        val deskA = service("Desk A")
        tracker.onServiceFound(deskA)
        tracker.onServiceFound(deskA)
        tracker.onServiceFound(deskA)
        val resolve = tracker.nextResolve()
        assertEquals(1, resolve.attempt)
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
        tracker.onResolved(deskA, listOf("192.168.1.20"))

        // Already visible: a repeated onServiceFound must not trigger another resolve.
        tracker.onServiceFound(deskA)
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
        assertEquals(1, tracker.results().size)
    }

    @Test
    fun multipleAddressesPreferPrivateIpv4AndSkipPublicOverlayAndLinkLocal() {
        val tracker = DiscoveryTracker()
        val desk = service("Desk A")
        tracker.onServiceFound(desk)
        tracker.nextResolve()
        assertEquals(
            DiscoveryTracker.ResolutionResult.ACCEPTED,
            tracker.onResolved(
                desk,
                listOf("fe80::1%wlan0", "100.64.0.9", "8.8.8.8", "192.168.1.20"),
            ),
        )
        assertEquals("192.168.1.20", tracker.results().single().host)
        assertEquals("192.168.1.20:3083", tracker.results().single().endpointKey)
    }

    @Test
    fun addressesWithNoPrivateLanEndpointAreRetriedThenDropped() {
        val tracker = DiscoveryTracker(maxResolveAttempts = 3)
        val desk = service("Desk A")
        tracker.onServiceFound(desk)
        for (expectedAttempt in 1..3) {
            val resolve = tracker.nextResolve()
            assertEquals(expectedAttempt, resolve.attempt)
            val result = tracker.onResolved(desk, listOf("8.8.8.8", "100.64.0.9"))
            assertEquals(
                if (expectedAttempt < 3) DiscoveryTracker.ResolutionResult.RETRY
                else DiscoveryTracker.ResolutionResult.DROPPED,
                result,
            )
        }
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
        assertTrue(tracker.results().isEmpty())
    }

    @Test
    fun transientResolveFailuresRetryAndNonRetryableFailuresDrop() {
        val tracker = DiscoveryTracker(maxResolveAttempts = 3)
        val deskA = service("Desk A")
        val deskB = service("Desk B", port = 7691)
        tracker.onServiceFound(deskA)
        tracker.onServiceFound(deskB)

        val first = tracker.nextResolve()
        assertEquals("Desk A", first.service.serviceName)
        assertEquals(
            DiscoveryTracker.ResolutionResult.RETRY,
            tracker.onResolveFailed(deskA, retryable = true),
        )
        // A retry is resolved before newer services.
        val second = tracker.nextResolve()
        assertEquals("Desk A", second.service.serviceName)
        assertEquals(2, second.attempt)
        assertEquals(
            DiscoveryTracker.ResolutionResult.DROPPED,
            tracker.onResolveFailed(deskA, retryable = false),
        )

        val third = tracker.nextResolve()
        assertEquals("Desk B", third.service.serviceName)
        assertEquals(1, third.attempt)
        assertEquals(
            DiscoveryTracker.ResolutionResult.RETRY,
            tracker.onResolveFailed(deskB, retryable = true),
        )
        val secondB = tracker.nextResolve()
        assertEquals(2, secondB.attempt)
        assertEquals(
            DiscoveryTracker.ResolutionResult.RETRY,
            tracker.onResolveFailed(deskB, retryable = true),
        )
        val last = tracker.nextResolve()
        assertEquals(3, last.attempt)
        assertEquals(
            DiscoveryTracker.ResolutionResult.DROPPED,
            tracker.onResolveFailed(deskB, retryable = true),
        )
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
        assertTrue(tracker.results().isEmpty())
    }

    @Test
    fun serviceLossRemovesItsResultAndALateResolutionIsIgnored() {
        val tracker = DiscoveryTracker()
        val desk = service("Desk A")
        tracker.onServiceFound(desk)
        tracker.nextResolve()
        tracker.onResolved(desk, listOf("192.168.1.20"))
        assertEquals(1, tracker.results().size)

        assertTrue("losing a visible service changes the results", tracker.onServiceLost("Desk A"))
        assertTrue(tracker.results().isEmpty())
        assertFalse("a second loss is not a change", tracker.onServiceLost("Desk A"))

        // Lost while resolving: the resolution that arrives afterwards is ignored.
        tracker.onServiceFound(desk)
        tracker.nextResolve()
        assertFalse(tracker.onServiceLost("Desk A"))
        assertEquals(
            DiscoveryTracker.ResolutionResult.IGNORED,
            tracker.onResolved(desk, listOf("192.168.1.20")),
        )
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
        assertTrue(tracker.results().isEmpty())
    }

    @Test
    fun aServiceLostThenReFoundWhileResolvingIsAcceptedAgain() {
        val tracker = DiscoveryTracker()
        val desk = service("Desk A")
        tracker.onServiceFound(desk)
        tracker.nextResolve()
        assertFalse(tracker.onServiceLost("Desk A"))
        tracker.onServiceFound(desk)
        assertEquals(
            DiscoveryTracker.ResolutionResult.ACCEPTED,
            tracker.onResolved(desk, listOf("192.168.1.20")),
        )
        assertEquals(listOf("192.168.1.20:3083"), tracker.results().map { it.endpointKey })
    }

    @Test
    fun changedAddressReplacesThePreviousEndpointForTheSameService() {
        val tracker = DiscoveryTracker()
        val desk = service("Desk A")
        tracker.onServiceFound(desk)
        tracker.nextResolve()
        tracker.onResolved(desk, listOf("192.168.1.20"))
        assertEquals(listOf("192.168.1.20:3083"), tracker.results().map { it.endpointKey })

        assertTrue(tracker.onServiceLost("Desk A"))
        tracker.onServiceFound(desk)
        tracker.nextResolve()
        tracker.onResolved(desk, listOf("192.168.1.30"))
        assertEquals(listOf("192.168.1.30:3083"), tracker.results().map { it.endpointKey })
    }

    @Test
    fun resultsAreDeduplicatedByEndpointAcrossServiceInstances() {
        val tracker = DiscoveryTracker()
        val deskA = service("Desk A")
        val deskB = service("Desk B", displayName = "Desk B")
        tracker.onServiceFound(deskA)
        tracker.onServiceFound(deskB)
        tracker.nextResolve()
        tracker.onResolved(deskA, listOf("192.168.1.20"))
        tracker.nextResolve()
        tracker.onResolved(deskB, listOf("192.168.1.20"))
        assertEquals(1, tracker.results().size)
        assertEquals("192.168.1.20:3083", tracker.results().single().endpointKey)
        assertEquals("Desk B", tracker.results().single().displayName)
    }

    @Test
    fun aLostServiceThatWasStillQueuedIsNeverResolved() {
        val tracker = DiscoveryTracker()
        tracker.onServiceFound(service("Desk A"))
        tracker.onServiceLost("Desk A")
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
        assertTrue(tracker.results().isEmpty())
    }

    @Test
    fun clearStopsCallbacksAndPumps() {
        val tracker = DiscoveryTracker()
        val desk = service("Desk A")
        tracker.onServiceFound(desk)
        val resolve = tracker.nextResolve()
        tracker.onResolved(desk, listOf("192.168.1.20"))
        assertEquals(1, tracker.results().size)

        tracker.clear()
        assertTrue(tracker.results().isEmpty())
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
        assertEquals(
            DiscoveryTracker.ResolutionResult.IGNORED,
            tracker.onResolved(desk, listOf("192.168.1.20")),
        )
        assertEquals(
            DiscoveryTracker.ResolutionResult.IGNORED,
            tracker.onResolveFailed(resolve.service, retryable = true),
        )
        tracker.onServiceFound(service("Desk B", port = 7691))
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
        assertFalse(tracker.onServiceLost("Desk A"))
    }

    @Test
    fun resolvedPortAndAttributesAreUsedWhenAndroidFoundOnlyCarriesNameAndType() {
        // Reproduces Android 15: onServiceFound gives name/type only (port 0,
        // empty TXT). The resolved NsdServiceInfo carries the endpoint data.
        val tracker = DiscoveryTracker()
        val found = DiscoveryTracker.Service(
            serviceName = "found-instance",
            port = 0,
            attributes = emptyMap(),
        )
        tracker.onServiceFound(found)
        val step = tracker.nextResolve()
        assertEquals(0, step.service.port)
        assertTrue(step.service.attributes.isEmpty())

        val accepted = tracker.onResolved(
            service = found,
            addresses = listOf("192.168.0.15"),
            resolvedName = "AgentLAN QA DSH",
            resolvedPort = 3999,
            resolvedAttributes = mapOf(
                "version" to "1".toByteArray(),
                "harness" to "dsh".toByteArray(),
                "name" to "AgentLAN QA DSH".toByteArray(),
            ),
        )
        assertEquals(DiscoveryTracker.ResolutionResult.ACCEPTED, accepted)
        val host = tracker.results().single()
        assertEquals("192.168.0.15:3999", host.endpointKey)
        assertEquals(3999, host.port)
        assertEquals("AgentLAN QA DSH", host.displayName)
        assertEquals("dsh", host.harnessHint)
        assertEquals(1, step.attempt)
    }

    @Test
    fun resolvedNameIsUsedForDisplayWhenTxtNameIsAbsent() {
        val tracker = DiscoveryTracker()
        val found = DiscoveryTracker.Service(serviceName = "_agentlan", port = 0, attributes = emptyMap())
        tracker.onServiceFound(found)
        tracker.nextResolve()
        assertEquals(
            DiscoveryTracker.ResolutionResult.ACCEPTED,
            tracker.onResolved(
                service = found,
                addresses = listOf("192.168.0.15"),
                resolvedName = "AgentLAN QA DSH",
                resolvedPort = 3999,
                resolvedAttributes = mapOf("harness" to "pi".toByteArray()),
            ),
        )
        val host = tracker.results().single()
        assertEquals("AgentLAN QA DSH", host.displayName)
        assertEquals("pi", host.harnessHint)
        assertEquals("192.168.0.15:3999", host.endpointKey)
    }

    @Test
    fun resolvedInfoOverridesStaleFoundPortAndAttributes() {
        val tracker = DiscoveryTracker()
        val found = DiscoveryTracker.Service(
            serviceName = "Desk A",
            port = 3083,
            attributes = mapOf("harness" to "dsh".toByteArray(), "name" to "Stale".toByteArray()),
        )
        tracker.onServiceFound(found)
        tracker.nextResolve()
        assertEquals(
            DiscoveryTracker.ResolutionResult.ACCEPTED,
            tracker.onResolved(
                service = found,
                addresses = listOf("192.168.1.20"),
                resolvedName = "Desk A",
                resolvedPort = 3999,
                resolvedAttributes = mapOf("harness" to "pi".toByteArray(), "name" to "Fresh".toByteArray()),
            ),
        )
        val host = tracker.results().single()
        assertEquals("192.168.1.20:3999", host.endpointKey)
        assertEquals("Fresh", host.displayName)
        assertEquals("pi", host.harnessHint)
    }

    @Test
    fun resolvedZeroPortIsStillRejectedRetriedAndDroppedWithoutResults() {
        val tracker = DiscoveryTracker(maxResolveAttempts = 2)
        val found = DiscoveryTracker.Service(serviceName = "AgentLAN QA DSH", port = 0, attributes = emptyMap())
        tracker.onServiceFound(found)
        val attributes = mapOf("harness" to "dsh".toByteArray(), "name" to "AgentLAN QA DSH".toByteArray())

        tracker.nextResolve()
        assertEquals(
            DiscoveryTracker.ResolutionResult.RETRY,
            tracker.onResolved(
                service = found,
                addresses = listOf("192.168.0.15"),
                resolvedPort = 0,
                resolvedAttributes = attributes,
            ),
        )
        // The retry still uses the resolved TXT attributes, but a zero port is never accepted.
        val retry = tracker.nextResolve()
        assertEquals(2, retry.attempt)
        assertEquals(
            DiscoveryTracker.ResolutionResult.DROPPED,
            tracker.onResolved(
                service = found,
                addresses = listOf("192.168.0.15"),
                resolvedPort = 0,
                resolvedAttributes = attributes,
            ),
        )
        assertTrue(tracker.results().isEmpty())
        assertEquals(DiscoveryTracker.Step.Idle, tracker.pump())
    }
}
