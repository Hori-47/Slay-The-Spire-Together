package io.spirecoop.mod;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded asynchronous file I/O over detached, read-only snapshots. */
final class SnapshotWriter {
    private static final Logger LOG = LogManager.getLogger(SnapshotWriter.class.getName());
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter
            .ofPattern("uuuuMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC);
    private final Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
    private final AtomicReference<String> status = new AtomicReference<String>("Ready (F9)");
    private final AtomicLong sequence = new AtomicLong();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L,
            TimeUnit.MILLISECONDS, new ArrayBlockingQueue<Runnable>(4), new ThreadFactory() {
                @Override
                public Thread newThread(Runnable task) {
                    Thread thread = new Thread(task, "spire-coop-diagnostic-writer");
                    thread.setDaemon(true);
                    return thread;
                }
            });

    String directory() {
        String configured = System.getProperty("spirecoop.logs", "spirecoop-logs").trim();
        return configured.isEmpty() ? "spirecoop-logs" : configured;
    }

    String status() {
        return status.get();
    }

    void reportFailure(String message) {
        status.set(message);
    }

    void write(final Map<String, Object> snapshot) {
        status.set("Writing...");
        final String name = "snapshot-" + FILE_TIME.format(Instant.now())
                + "-" + sequence.incrementAndGet() + ".json";
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    Path temporary = null;
                    try {
                        Path output = Paths.get(directory()).toAbsolutePath().normalize();
                        Files.createDirectories(output);
                        Path destination = output.resolve(name);
                        temporary = Files.createTempFile(output, "snapshot-", ".tmp");
                        Files.write(temporary, gson.toJson(snapshot).getBytes(StandardCharsets.UTF_8));
                        try {
                            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
                        } catch (AtomicMoveNotSupportedException exception) {
                            Files.move(temporary, destination);
                        }
                        status.set("Saved " + name);
                        LOG.info("Read-only diagnostic snapshot saved: " + destination);
                    } catch (IOException | RuntimeException exception) {
                        status.set("Write failed; see game log");
                        LOG.error("Could not write diagnostic snapshot", exception);
                    } finally {
                        if (temporary != null) {
                            try {
                                Files.deleteIfExists(temporary);
                            } catch (IOException exception) {
                                LOG.warn("Could not remove our unfinished snapshot file: " + temporary);
                            }
                        }
                    }
                }
            });
        } catch (RejectedExecutionException exception) {
            status.set("Writer busy; retry F9 later");
            LOG.warn("Snapshot queue is full; this request was not written.");
        }
    }
}
