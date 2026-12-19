package dev.agentlan.mobile.session

import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.support.FakeHost
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConnectionConnectorTest {

    private lateinit var host: FakeHost
    private val connector = ConnectionConnector(AgentLanHttp())

    @Before
    fun setUp() {
        host = FakeHost().start()
    }

    @After
    fun tearDown() {
        host.shutdown()
    }

    @Test
    fun identifiesTheHarnessAndLogsInWithThePin() = runBlocking {
        val outcome = connector.verify("localhost", host.server.port, "123456")
        assertTrue(outcome is ConnectionConnector.Outcome.Connected)
        val connected = outcome as ConnectionConnector.Outcome.Connected
        assertEquals("dsh", connected.info.harness)
        assertEquals("Desk DSH", connected.info.name)
        assertEquals(1, connected.info.protocol)
        assertEquals(1, host.loginCount.get())
        assertEquals(listOf("123456"), host.loginPins.toList())
        assertEquals(0, host.wsConnections.get())
    }

    @Test
    fun wrongPinFailsWithRemainingAttempts() = runBlocking {
        val outcome = connector.verify("localhost", host.server.port, "000000")
        assertTrue(outcome is ConnectionConnector.Outcome.Failed)
        val failed = outcome as ConnectionConnector.Outcome.Failed
        assertTrue(failed.message.contains("not accepted"))
        assertEquals(4, failed.remainingAttempts)
        assertEquals("unauthorized", failed.code)
        assertEquals(1, host.loginCount.get())
        assertEquals(0, host.wsConnections.get())
    }

    @Test
    fun unknownHarnessIsIdentifiedButNeverLoggedInto() = runBlocking {
        host.harness = "future"
        val outcome = connector.verify("localhost", host.server.port, "123456")
        assertTrue(outcome is ConnectionConnector.Outcome.Unsupported)
        val unsupported = outcome as ConnectionConnector.Outcome.Unsupported
        assertEquals("future", unsupported.info.harness)
        assertEquals("Desk DSH", unsupported.info.name)
        assertEquals(0, host.loginCount.get())
        assertEquals(0, host.wsAttempts.get())
    }

    @Test
    fun wrongProtocolVersionIsRejectedBeforeLogin() = runBlocking {
        host.protocol = 2
        val outcome = connector.verify("localhost", host.server.port, "123456")
        assertTrue(outcome is ConnectionConnector.Outcome.Failed)
        val failed = outcome as ConnectionConnector.Outcome.Failed
        assertTrue(failed.message.startsWith("Not supported yet:"))
        assertTrue(failed.message.contains("protocol 2"))
        assertEquals("not-supported", failed.code)
        assertEquals(0, host.loginCount.get())
    }

    @Test
    fun invalidPinIsRejectedBeforeAnyLoginRequest() = runBlocking {
        val outcome = connector.verify("localhost", host.server.port, "123")
        assertTrue(outcome is ConnectionConnector.Outcome.Failed)
        assertTrue((outcome as ConnectionConnector.Outcome.Failed).message.contains("six digits"))
        assertEquals(0, host.loginCount.get())
        assertEquals(1, host.infoCount.get())
    }

    @Test
    fun publicAddressesAreRejectedBeforeAnyRequest() = runBlocking {
        val outcome = connector.verify("8.8.8.8", 3083, "123456")
        assertTrue(outcome is ConnectionConnector.Outcome.Failed)
        assertTrue((outcome as ConnectionConnector.Outcome.Failed).message.contains("private LAN", ignoreCase = true))
        assertEquals(0, host.infoCount.get())
    }

    @Test
    fun overlayAddressesAreRejectedBeforeAnyRequest() = runBlocking {
        val outcome = connector.verify("100.64.1.2", 3083, "123456")
        assertTrue(outcome is ConnectionConnector.Outcome.Failed)
        assertFalse((outcome as ConnectionConnector.Outcome.Failed).message.isBlank())
        assertEquals(0, host.infoCount.get())
    }

    @Test
    fun unreachableHostFailsReadably() = runBlocking {
        val port = host.server.port
        host.shutdown()
        val outcome = connector.verify("localhost", port, "123456")
        assertTrue(outcome is ConnectionConnector.Outcome.Failed)
        assertNotNull((outcome as ConnectionConnector.Outcome.Failed).message)
        assertFalse(outcome.message.isBlank())
    }
}
