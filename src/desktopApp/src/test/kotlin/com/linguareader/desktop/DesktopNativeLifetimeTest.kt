package com.linguareader.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class DesktopNativeLifetimeTest {
    private class Resource : AutoCloseable {
        val closes = AtomicInteger()
        override fun close() { closes.incrementAndGet() }
    }

    @Test(timeout = 3_000) fun closingDuringPausedInitializationDoesNotWaitAndDisposesLateResult() = runBlocking {
        val lifetime = DesktopNativeLifetime<Resource>()
        val started = CompletableDeferred<Unit>()
        val finishInitialization = CompletableDeferred<Unit>()
        val result = Resource()
        val initializer = launch(Dispatchers.Default) {
            val ticket = lifetime.ticket()!!
            started.complete(Unit)
            finishInitialization.await() // Represents a native install/download that has not returned.
            assertFalse(lifetime.publish(ticket, result))
        }
        started.await()
        lifetime.close() // Must return before the initializer is released, without an init monitor.
        assertNull(lifetime.ticket())
        assertNull(lifetime.current())
        finishInitialization.complete(Unit)
        initializer.join()
        assertEquals(1, result.closes.get())
        assertNull(lifetime.current())
    }

    @Test fun publishedResourceIsTakenOnceAndCannotBeRepublishedAfterClose() {
        val lifetime = DesktopNativeLifetime<Resource>()
        val ticket = lifetime.ticket()!!
        val resource = Resource()
        assertTrue(lifetime.publish(ticket, resource))
        assertSame(resource, lifetime.current())
        lifetime.close()
        lifetime.close()
        assertEquals(1, resource.closes.get())
        assertFalse(lifetime.isActive(ticket))
        val late = Resource()
        assertFalse(lifetime.publish(ticket, late))
        assertEquals(1, late.closes.get())
    }

    @Test fun failedSetupCanDiscardOnlyItsOwnPublishedResource() {
        val lifetime = DesktopNativeLifetime<Resource>()
        val first = Resource()
        val ticket = lifetime.ticket()!!
        assertTrue(lifetime.publish(ticket, first))
        lifetime.discard(first)
        assertNull(lifetime.current())
        assertEquals(1, first.closes.get())
        val retry = Resource()
        assertTrue(lifetime.publish(ticket, retry))
        lifetime.close()
        assertEquals(1, retry.closes.get())
    }
}
