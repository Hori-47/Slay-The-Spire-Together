package io.spirecoop.transport;

import io.spirecoop.core.Command;
import java.io.IOException;
import java.net.*;
import java.util.concurrent.atomic.AtomicReference;

/** Real TCP backpressure: a peer that never reads must not strand the writer. */
public final class SocketFramesSelfTest {
    public static void main(String[] args) throws Exception {
        try (ServerSocket server = new ServerSocket()) {
            server.setReceiveBufferSize(1024);
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            try (final Socket sender = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
                    Socket receiver = server.accept()) {
                sender.setSendBufferSize(1024); receiver.setReceiveBufferSize(1024);
                final AtomicReference<Throwable> result = new AtomicReference<Throwable>();
                Thread writer = new Thread(new Runnable() { public void run() {
                    try {
                        for (int i = 1; i <= 10000; i++) {
                            SocketFrames.write(sender, WireMessage.command(new Command("test", "A", i, "PLAY_CARD", new byte[60000])));
                        }
                        result.set(new AssertionError("Receiver unexpectedly consumed all frames"));
                    } catch (Throwable error) { result.set(error); }
                } }); writer.setDaemon(true);
                long start = System.nanoTime(); writer.start(); writer.join(7000);
                if (writer.isAlive() || !(result.get() instanceof IOException) || !sender.isClosed()
                        || System.nanoTime() - start > 7000000000L) {
                    throw new AssertionError("Blocked writer was not stopped by its deadline", result.get());
                }
            }
        }
        System.out.println("SocketFramesSelfTest: PASS (blocked TCP writer closed within deadline)");
    }
}
