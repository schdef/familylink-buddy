package com.familylink.buddy.child

import com.familylink.buddy.child.service.NsdHelper
import com.familylink.buddy.child.service.NsdHelper.DelayedTaskScheduler
import com.familylink.buddy.child.service.NsdHelper.NetworkChangeController
import com.familylink.buddy.child.service.NsdHelper.WifiNetworkSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NsdHelperLogicTest {

    private class FakeScheduler : DelayedTaskScheduler {
        data class ScheduledTask(
            val id: Int,
            val delayMs: Long,
            val action: Runnable,
            var cancelled: Boolean = false,
            var executed: Boolean = false
        )

        private var nextId = 1
        val tasks = mutableListOf<ScheduledTask>()

        override fun schedule(delayMs: Long, action: Runnable): Any {
            val task = ScheduledTask(nextId++, delayMs, action)
            tasks.add(task)
            return task
        }

        override fun cancel(handle: Any) {
            if (handle is ScheduledTask) {
                handle.cancelled = true
            }
        }

        fun activeTasks(): List<ScheduledTask> = tasks.filter { !it.cancelled && !it.executed }

        fun runAllActive() {
            val pending = activeTasks().toList()
            for (task in pending) {
                task.executed = true
                task.action.run()
            }
        }
    }

    @Test
    fun testServiceConstants() {
        assertEquals("_familylinkbuddy._tcp", NsdHelper.SERVICE_TYPE)
        assertEquals(8085, NsdHelper.PORT)
        assertTrue(NsdHelper.REREGISTER_DEBOUNCE_MS > 0L)
    }

    @Test
    fun testInitialNetworkAlreadyRegisteredIsNoOp() {
        val initial = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.50"))
        val result = NsdHelper.evaluateNetworkUpdate(
            previousSnapshot = null,
            incomingSnapshot = initial,
            isServiceRegistered = true,
            hadNetworkLoss = false
        )

        assertFalse(result.shouldReregister)
        assertEquals(initial, result.nextSnapshot)
        assertFalse(result.nextHadNetworkLoss)
        assertEquals("initial_network_already_registered", result.reason)
    }

    @Test
    fun testInitialNetworkWhenNotRegisteredTriggersReregister() {
        val initial = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.50"))
        val result = NsdHelper.evaluateNetworkUpdate(
            previousSnapshot = null,
            incomingSnapshot = initial,
            isServiceRegistered = false,
            hadNetworkLoss = false
        )

        assertTrue(result.shouldReregister)
        assertEquals(initial, result.nextSnapshot)
        assertFalse(result.nextHadNetworkLoss)
        assertEquals("initial_network_not_registered", result.reason)
    }

    @Test
    fun testSameNetworkAndSameIpv4IsNoOp() {
        val snapshot = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.50"))
        val result = NsdHelper.evaluateNetworkUpdate(
            previousSnapshot = snapshot,
            incomingSnapshot = snapshot.copy(),
            isServiceRegistered = true,
            hadNetworkLoss = false
        )

        assertFalse(result.shouldReregister)
        assertEquals(snapshot, result.nextSnapshot)
        assertEquals("unchanged", result.reason)
    }

    @Test
    fun testSameNetworkWhenServiceNotRegisteredTriggersReregister() {
        val snapshot = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.50"))
        val result = NsdHelper.evaluateNetworkUpdate(
            previousSnapshot = snapshot,
            incomingSnapshot = snapshot,
            isServiceRegistered = false,
            hadNetworkLoss = false
        )

        assertTrue(result.shouldReregister)
        assertEquals(snapshot, result.nextSnapshot)
        assertEquals("service_not_registered_on_active_network", result.reason)
    }

    @Test
    fun testNetworkHandleChangeTriggersReregisterEvenWithSameIp() {
        val homeRouter = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.50"))
        val officeRouter = WifiNetworkSnapshot(networkHandle = 200L, ipv4Addresses = setOf("192.168.1.50"))

        val result = NsdHelper.evaluateNetworkUpdate(
            previousSnapshot = homeRouter,
            incomingSnapshot = officeRouter,
            isServiceRegistered = true,
            hadNetworkLoss = false
        )

        assertTrue(result.shouldReregister)
        assertEquals(officeRouter, result.nextSnapshot)
        assertEquals("network_handle_changed", result.reason)
    }

    @Test
    fun testIpv4AddressChangeOnSameNetworkTriggersReregister() {
        val before = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.50"))
        val after = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.88"))

        val result = NsdHelper.evaluateNetworkUpdate(
            previousSnapshot = before,
            incomingSnapshot = after,
            isServiceRegistered = true,
            hadNetworkLoss = false
        )

        assertTrue(result.shouldReregister)
        assertEquals(after, result.nextSnapshot)
        assertEquals("ipv4_addresses_changed", result.reason)
    }

    @Test
    fun testTransientEmptyIpv4OnSameNetworkIsIgnored() {
        val before = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.50"))
        val transientEmpty = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = emptySet())

        val result = NsdHelper.evaluateNetworkUpdate(
            previousSnapshot = before,
            incomingSnapshot = transientEmpty,
            isServiceRegistered = true,
            hadNetworkLoss = false
        )

        assertFalse(result.shouldReregister)
        assertEquals(before, result.nextSnapshot)
        assertEquals("transient_empty_ipv4_ignored", result.reason)
    }

    @Test
    fun testReconnectAfterNetworkLossTriggersReregister() {
        val reconnected = WifiNetworkSnapshot(networkHandle = 100L, ipv4Addresses = setOf("192.168.1.50"))
        val result = NsdHelper.evaluateNetworkUpdate(
            previousSnapshot = null,
            incomingSnapshot = reconnected,
            isServiceRegistered = true,
            hadNetworkLoss = true
        )

        assertTrue(result.shouldReregister)
        assertEquals(reconnected, result.nextSnapshot)
        assertFalse(result.nextHadNetworkLoss)
        assertEquals("wifi_reconnected_after_loss", result.reason)
    }

    @Test
    fun testControllerDebouncesRapidNetworkAndIpChanges() {
        val scheduler = FakeScheduler()
        var reregisterCount = 0
        val controller = NetworkChangeController(
            debounceMs = 600L,
            scheduler = scheduler,
            onReregister = { reregisterCount++ }
        )

        // Initial Wi-Fi already registered -> no-op
        val initialResult = controller.onNetworkUpdated(
            WifiNetworkSnapshot(100L, setOf("192.168.1.50")),
            isServiceRegistered = true
        )
        assertFalse(initialResult.shouldReregister)
        assertEquals(0, scheduler.tasks.size)

        // Rapid transition: new network + 2 DHCP link property updates
        controller.onNetworkUpdated(
            WifiNetworkSnapshot(200L, emptySet()),
            isServiceRegistered = true
        )
        assertEquals(1, scheduler.activeTasks().size)

        controller.onNetworkUpdated(
            WifiNetworkSnapshot(200L, setOf("10.0.0.12")),
            isServiceRegistered = true
        )
        assertEquals(2, scheduler.tasks.size)
        assertTrue(scheduler.tasks[0].cancelled)
        assertEquals(1, scheduler.activeTasks().size)

        controller.onNetworkUpdated(
            WifiNetworkSnapshot(200L, setOf("10.0.0.12", "10.0.0.13")),
            isServiceRegistered = true
        )
        assertEquals(3, scheduler.tasks.size)
        assertTrue(scheduler.tasks[1].cancelled)
        assertEquals(1, scheduler.activeTasks().size)
        assertEquals(600L, scheduler.activeTasks().single().delayMs)
        assertEquals(0, reregisterCount)

        // Duplicate unchanged callback should not cancel the pending debounced task
        val unchanged = controller.onNetworkUpdated(
            WifiNetworkSnapshot(200L, setOf("10.0.0.12", "10.0.0.13")),
            isServiceRegistered = true
        )
        assertFalse(unchanged.shouldReregister)
        assertEquals(1, scheduler.activeTasks().size)

        // Fire debounced task -> single reregisterService() call
        scheduler.runAllActive()
        assertEquals(1, reregisterCount)
    }

    @Test
    fun testControllerIgnoresStaleNetworkLossAndCancelsPendingOnActiveLoss() {
        val scheduler = FakeScheduler()
        var reregisterCount = 0
        val controller = NetworkChangeController(
            debounceMs = 600L,
            scheduler = scheduler,
            onReregister = { reregisterCount++ }
        )

        // Track network 100
        controller.onNetworkUpdated(
            WifiNetworkSnapshot(100L, setOf("192.168.1.10")),
            isServiceRegistered = true
        )
        // Switch to network 200 (schedules debounce)
        controller.onNetworkUpdated(
            WifiNetworkSnapshot(200L, setOf("192.168.2.20")),
            isServiceRegistered = true
        )
        assertEquals(1, scheduler.activeTasks().size)

        // Old network 100 reports onLost -> must NOT cancel network 200's pending task
        controller.onNetworkLost(100L)
        assertEquals(1, scheduler.activeTasks().size)

        // Active network 200 reports onLost -> cancels pending task and marks loss
        controller.onNetworkLost(200L)
        assertEquals(0, scheduler.activeTasks().size)
        assertTrue(controller.hasTrackedNetworkOrLoss())

        scheduler.runAllActive()
        assertEquals(0, reregisterCount)

        // Reconnect on network 200 schedules reregister again
        val reconnect = controller.onNetworkUpdated(
            WifiNetworkSnapshot(200L, setOf("192.168.2.20")),
            isServiceRegistered = true
        )
        assertTrue(reconnect.shouldReregister)
        scheduler.runAllActive()
        assertEquals(1, reregisterCount)
    }

    @Test
    fun testControllerResetClearsStateAndCancelsPendingTasks() {
        val scheduler = FakeScheduler()
        var reregisterCount = 0
        val controller = NetworkChangeController(
            debounceMs = 600L,
            scheduler = scheduler,
            onReregister = { reregisterCount++ }
        )

        controller.onNetworkUpdated(
            WifiNetworkSnapshot(100L, setOf("192.168.1.10")),
            isServiceRegistered = false
        )
        assertEquals(1, scheduler.activeTasks().size)

        controller.reset()
        assertFalse(controller.hasTrackedNetworkOrLoss())
        assertEquals(0, scheduler.activeTasks().size)

        scheduler.runAllActive()
        assertEquals(0, reregisterCount)

        // After reset, next callback with registered service is treated as initial no-op
        val afterReset = controller.onNetworkUpdated(
            WifiNetworkSnapshot(100L, setOf("192.168.1.10")),
            isServiceRegistered = true
        )
        assertFalse(afterReset.shouldReregister)
        assertEquals("initial_network_already_registered", afterReset.reason)
    }
}
