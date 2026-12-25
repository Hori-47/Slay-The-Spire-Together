package io.spirecoop.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Deterministic binary payload for USE_POTION commands: (slot, optional targetId). */
public final class PotionUseInput {
    private static final byte VERSION = 1;
    public static final int MAX_SLOT = 9;
    private final int slot;
    private final String targetId;

    public PotionUseInput(int slot, String targetId) {
        if (slot < 0 || slot > MAX_SLOT) {
            throw new IllegalArgumentException("Invalid potion slot: " + slot);
        }
        String normalized = targetId == null ? "" : targetId;
        if (!normalized.isEmpty()) {
            Command.checkedIdentifier(normalized, "potion target");
        }
        this.slot = slot;
        this.targetId = normalized;
    }

    public int getSlot() { return slot; }
    public String getTargetId() { return targetId; }

    public byte[] encode() {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeByte(VERSION);
            out.writeInt(slot);
            byte[] targetBytes = targetId.getBytes(StandardCharsets.UTF_8);
            out.writeInt(targetBytes.length);
            out.write(targetBytes);
            out.flush();
            return buffer.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static PotionUseInput decode(byte[] payload) {
        if (payload == null || payload.length < 9 || payload.length > 256) {
            throw new IllegalArgumentException("Invalid potion payload length");
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
            if (in.readByte() != VERSION) {
                throw new IllegalArgumentException("Unsupported potion payload version");
            }
            int slot = in.readInt();
            int len = in.readInt();
            if (len < 0 || len > Command.MAX_ID_BYTES) {
                throw new IllegalArgumentException("Invalid potion target length");
            }
            byte[] bytes = new byte[len];
            in.readFully(bytes);
            if (in.available() != 0) {
                throw new IllegalArgumentException("Trailing potion payload bytes");
            }
            String target = new String(bytes, StandardCharsets.UTF_8);
            if (!java.util.Arrays.equals(bytes, target.getBytes(StandardCharsets.UTF_8))) {
                throw new IllegalArgumentException("Invalid UTF-8 potion target");
            }
            return new PotionUseInput(slot, target);
        } catch (IOException error) {
            throw new IllegalArgumentException("Truncated potion payload", error);
        }
    }
}
