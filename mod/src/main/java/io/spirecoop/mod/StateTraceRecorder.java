package io.spirecoop.mod;

import io.spirecoop.core.Checksums;
import java.nio.file.*;
import java.util.Locale;
import java.util.Map;

/** Durable, private completion evidence for isolated development sessions. */
final class StateTraceRecorder {
    static void record(VanillaCombatAdapter game, long sequence, String expectedHash) {
        try {
            byte[] bytes=game.canonicalBytes();
            if(!Checksums.sha256(bytes).equals(expectedHash)){throw new IllegalStateException("State changed after completion");}
            Map<String,Object> fields=StateTraceInspector.inspect(bytes);
            if(((Number)fields.get("action")).longValue()!=sequence){throw new IllegalStateException("Trace action mismatch");}
            Path directory=IsolatedRuntime.require().resolve("trace-states"); Files.createDirectories(directory);
            Files.write(directory.resolve(String.format(Locale.ROOT,"%06d.bin",sequence)),bytes,StandardOpenOption.CREATE_NEW);
        } catch(Exception error){throw new IllegalStateException("Cannot record completed state",error);}
    }
}
