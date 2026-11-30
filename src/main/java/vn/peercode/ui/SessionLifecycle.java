package vn.peercode.ui;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Owns a desktop connection, including results that arrive after cancellation. */
public final class SessionLifecycle<T extends AutoCloseable> implements AutoCloseable {
    public enum Phase { IDLE, CONNECTING, CONNECTED, CLOSING, CLOSED }
    public record Snapshot<T>(Phase phase, T session, String error) {}

    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Consumer<Snapshot<T>> listener;
    private volatile Snapshot<T> snapshot = new Snapshot<>(Phase.IDLE, null, "");
    private Thread connectingThread;

    public SessionLifecycle(Consumer<Snapshot<T>> listener) {
        this.listener = Objects.requireNonNull(listener);
    }

    public Snapshot<T> snapshot() { return snapshot; }

    public synchronized void start(Callable<T> connect) {
        if (snapshot.phase() != Phase.IDLE) throw new IllegalStateException("Đợi phiên hiện tại đóng xong");
        publish(new Snapshot<>(Phase.CONNECTING, null, ""));
        workers.submit(() -> connect(connect));
    }

    private void connect(Callable<T> factory) {
        T candidate = null;
        String error = "";
        synchronized (this) {
            if (snapshot.phase() != Phase.CONNECTING) { finishClosing(""); return; }
            connectingThread = Thread.currentThread();
        }
        try {
            candidate = Objects.requireNonNull(factory.call(), "Không tìm thấy phiên");
            synchronized (this) {
                if (snapshot.phase() == Phase.CONNECTING && !Thread.currentThread().isInterrupted()) {
                    connectingThread = null;
                    publish(new Snapshot<>(Phase.CONNECTED, candidate, ""));
                    return;
                }
            }
        } catch (Exception failure) {
            error = message(failure);
        } finally {
            synchronized (this) { connectingThread = null; }
        }
        // A cancelled task still owns any late-created runtime and must release it.
        Thread.interrupted();
        error = closeSession(candidate, error);
        synchronized (this) {
            if (snapshot.phase() == Phase.CONNECTING) publish(new Snapshot<>(Phase.IDLE, null, error));
            else finishClosing(error);
        }
    }

    public synchronized void disconnect() {
        if (snapshot.phase() == Phase.CONNECTING) {
            publish(new Snapshot<>(Phase.CLOSING, null, ""));
            if (connectingThread != null) connectingThread.interrupt();
        } else if (snapshot.phase() == Phase.CONNECTED) {
            T previous = snapshot.session();
            publish(new Snapshot<>(Phase.CLOSING, null, ""));
            workers.submit(() -> {
                String error = closeSession(previous, "");
                synchronized (this) { finishClosing(error); }
            });
        }
    }

    private void finishClosing(String error) {
        if (snapshot.phase() == Phase.CLOSING) publish(new Snapshot<>(Phase.IDLE, null, error));
    }

    private void publish(Snapshot<T> value) {
        snapshot = value;
        listener.accept(value);
    }

    private static String closeSession(AutoCloseable session, String previousError) {
        if (session == null) return previousError;
        try { session.close(); return previousError; }
        catch (Exception error) { return message(error); }
    }

    private static String message(Exception error) {
        return error.getMessage() == null || error.getMessage().isBlank() ? error.getClass().getSimpleName() : error.getMessage();
    }

    @Override public synchronized void close() {
        if (snapshot.phase() == Phase.CLOSED) return;
        T session = snapshot.session();
        publish(new Snapshot<>(Phase.CLOSED, null, ""));
        if (connectingThread != null) connectingThread.interrupt();
        if (session != null) workers.submit(() -> closeSession(session, ""));
        workers.shutdown();
    }
}
