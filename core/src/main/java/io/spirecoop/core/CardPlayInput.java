package io.spirecoop.core;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;

/** Bounded card intent. Empty target means a card with no selected creature target. */
public final class CardPlayInput {
    private final String cardId, targetId;
    public CardPlayInput(String cardId, String targetId) {
        this.cardId = Command.checkedIdentifier(cardId, "cardId");
        if (targetId == null) { throw new IllegalArgumentException("Missing target field"); }
        this.targetId = targetId.isEmpty() ? "" : Command.checkedIdentifier(targetId, "targetId");
    }
    public String getCardId() { return cardId; }
    public String getTargetId() { return targetId; }
    public byte[] encode() {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeInt(1); write(out, cardId); write(out, targetId); out.flush();
            return buffer.toByteArray();
        } catch (IOException impossible) { throw new IllegalStateException(impossible); }
    }
    public static CardPlayInput decode(byte[] payload) {
        if (payload == null || payload.length > 12 + Command.MAX_ID_BYTES * 2) {
            throw new IllegalArgumentException("Invalid card intent size");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(payload));
            if (input.readInt() != 1) { throw new IOException("Unsupported card intent version"); }
            CardPlayInput result = new CardPlayInput(read(input), read(input));
            if (input.available() != 0) { throw new IOException("Trailing card intent bytes"); }
            return result;
        } catch (IOException error) { throw new IllegalArgumentException("Malformed card intent", error); }
    }
    private static void write(DataOutputStream output, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8); output.writeInt(bytes.length); output.write(bytes);
    }
    private static String read(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > Command.MAX_ID_BYTES || length > input.available()) { throw new IOException("Invalid identifier length"); }
        byte[] bytes = new byte[length]; input.readFully(bytes);
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }
}
