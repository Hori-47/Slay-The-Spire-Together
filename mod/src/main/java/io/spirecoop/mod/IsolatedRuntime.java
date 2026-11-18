package io.spirecoop.mod;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/** Shared launch guard for automated and interactive development arenas. */
final class IsolatedRuntime {
    static Path require() throws Exception {
        String nonce = System.getProperty("spirecoop.runId", "");
        Path root = Paths.get(System.getProperty("spirecoop.testRoot", "")).toRealPath();
        if (!nonce.matches("[a-f0-9]{32}") || !root.equals(Paths.get("").toRealPath())
                || !root.getFileName().toString().equals("isolated-combat-" + nonce)
                || !new String(Files.readAllBytes(root.resolve("harness-marker.txt")), StandardCharsets.UTF_8).trim().equals(nonce)
                || !Paths.get(System.getProperty("user.home")).toRealPath().startsWith(root)) {
            throw new IllegalStateException("Isolated runtime guard rejected invocation");
        }
        return root;
    }
}
