package vn.peercode.ui;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SessionLifecycleTest {
    private static void awaitPhase(SessionLifecycle<?> lifecycle, SessionLifecycle.Phase phase) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (lifecycle.snapshot().phase() != phase && System.nanoTime() < end) Thread.sleep(10);
        assertEquals(phase, lifecycle.snapshot().phase());
    }

    @Test void cancelledConnectionClosesLateRuntimeBeforeAllowingAnotherSession() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger closes = new AtomicInteger();
        try (var lifecycle = new SessionLifecycle<AutoCloseable>(s -> {})) {
            lifecycle.start(() -> {
                started.countDown();
                while (true) try { release.await(); break; } catch (InterruptedException ignored) { }
                return closes::incrementAndGet;
            });
            assertTrue(started.await(5, TimeUnit.SECONDS)); lifecycle.disconnect();
            assertEquals(SessionLifecycle.Phase.CLOSING, lifecycle.snapshot().phase());
            assertThrows(IllegalStateException.class, () -> lifecycle.start(() -> closes::incrementAndGet));
            release.countDown(); awaitPhase(lifecycle, SessionLifecycle.Phase.IDLE);
            assertEquals(1, closes.get()); assertNull(lifecycle.snapshot().session());
        }
    }

    @Test void disconnectWaitsForResourceReleaseAndIsIdempotent() throws Exception {
        CountDownLatch closing = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger closes = new AtomicInteger();
        try (var lifecycle = new SessionLifecycle<AutoCloseable>(s -> {})) {
            lifecycle.start(() -> () -> { closes.incrementAndGet(); closing.countDown(); release.await(); });
            awaitPhase(lifecycle, SessionLifecycle.Phase.CONNECTED);
            lifecycle.disconnect(); lifecycle.disconnect(); assertTrue(closing.await(5, TimeUnit.SECONDS));
            assertEquals(SessionLifecycle.Phase.CLOSING, lifecycle.snapshot().phase());
            release.countDown(); awaitPhase(lifecycle, SessionLifecycle.Phase.IDLE); assertEquals(1, closes.get());
        }
    }

    @Test void failedConnectionReturnsToIdleAndCanRetry() throws Exception {
        try (var lifecycle = new SessionLifecycle<AutoCloseable>(s -> {})) {
            lifecycle.start(() -> { throw new java.io.IOException("fixture failure"); });
            awaitPhase(lifecycle, SessionLifecycle.Phase.IDLE); assertEquals("fixture failure", lifecycle.snapshot().error());
            lifecycle.start(() -> () -> {}); awaitPhase(lifecycle, SessionLifecycle.Phase.CONNECTED);
        }
    }

    @Test void applicationCloseIsNonblockingAndDisposesLateResources() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1), closed = new CountDownLatch(1);
        var lifecycle = new SessionLifecycle<AutoCloseable>(s -> {});
        lifecycle.start(() -> {
            started.countDown(); while (true) try { release.await(); break; } catch (InterruptedException ignored) { }
            return closed::countDown;
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertTimeout(java.time.Duration.ofMillis(500), lifecycle::close);
        assertEquals(SessionLifecycle.Phase.CLOSED, lifecycle.snapshot().phase());
        release.countDown(); assertTrue(closed.await(5, TimeUnit.SECONDS));
        assertEquals(SessionLifecycle.Phase.CLOSED, lifecycle.snapshot().phase());
    }
}
