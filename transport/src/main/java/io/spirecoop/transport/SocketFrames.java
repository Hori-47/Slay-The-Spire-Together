package io.spirecoop.transport;

import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** SO_TIMEOUT bounds reads only; an independent timer also bounds blocked writes. */
final class SocketFrames {
    private static final ScheduledThreadPoolExecutor TIMER = timer();
    private SocketFrames() { }
    private static ScheduledThreadPoolExecutor timer() {
        ScheduledThreadPoolExecutor result = new ScheduledThreadPoolExecutor(1, new ThreadFactory() {
            public Thread newThread(Runnable task) {
                Thread thread = new Thread(task, "spirecoop-write-deadline"); thread.setDaemon(true); return thread;
            }
        });
        result.setRemoveOnCancelPolicy(true);
        return result;
    }
    static void write(final Socket socket, WireMessage message) throws IOException {
        final AtomicBoolean finished = new AtomicBoolean();
        ScheduledFuture<?> deadline = TIMER.schedule(new Runnable() { public void run() {
            if (finished.compareAndSet(false, true)) {
                try { socket.close(); } catch (IOException ignored) { }
            }
        } }, 2, TimeUnit.SECONDS);
        try {
            BinaryCodec.write(socket.getOutputStream(), message);
            if (!finished.compareAndSet(false, true)) { throw new IOException("Socket write timed out"); }
        } finally { finished.set(true); deadline.cancel(false); }
    }
}
