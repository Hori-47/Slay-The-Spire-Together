package io.spirecoop.transport;

import io.spirecoop.core.Command;
import io.spirecoop.core.Handshake;
import io.spirecoop.core.OrderedCommand;
import io.spirecoop.core.PlayerChoice;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Length-prefixed, big-endian, bounded protocol for the local transport diagnostic. */
public final class BinaryCodec {
    public static final int WIRE_VERSION = 1;
    public static final int MAX_FRAME_BYTES = Command.MAX_PAYLOAD_BYTES + 1024;
    private static final int MIN_FRAME_BYTES = 5;
    private BinaryCodec() { }

    public static void write(OutputStream output, WireMessage message) throws IOException {
        if (output == null || message == null) { throw new IllegalArgumentException("Missing stream or message"); }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream body = new DataOutputStream(bytes);
        body.writeInt(WIRE_VERSION);
        body.writeByte(message.getKind());
        switch (message.getKind()) {
            case WireMessage.HELLO:
                identity(body, message);
                string(body, message.getToken());
                body.writeInt(message.getHandshake().getProtocolVersion());
                string(body, message.getHandshake().getModVersion());
                string(body, message.getHandshake().getContentHash());
                break;
            case WireMessage.READY: identity(body, message); break;
            case WireMessage.COMMAND: command(body, message.getCommand()); break;
            case WireMessage.ORDERED:
                body.writeLong(message.getOrdered().getGlobalSequence());
                command(body, message.getOrdered().getCommand());
                break;
            case WireMessage.CHECKSUM:
                identity(body, message);
                body.writeLong(message.getSequence());
                string(body, message.getHash());
                break;
            case WireMessage.ERROR: string(body, message.getError()); break;
            case WireMessage.CHOICE: case WireMessage.CONFIRMED_CHOICE: case WireMessage.CHOICE_WAIT:
                PlayerChoice choice = message.getChoice();
                string(body, choice.getSessionId()); string(body, choice.getPlayerId());
                body.writeLong(choice.getActionSequence()); body.writeLong(choice.getChoiceId());
                body.writeInt(choice.getPayload().length); body.write(choice.getPayload()); break;
            default: throw new IOException("Unknown message type");
        }
        body.flush();
        byte[] frame = bytes.toByteArray();
        if (frame.length > MAX_FRAME_BYTES) { throw new IOException("Frame too large"); }
        synchronized (output) {
            DataOutputStream out = new DataOutputStream(output);
            out.writeInt(frame.length);
            out.write(frame);
            out.flush();
        }
    }

    /** Returns one complete message, or throws; even trailing bytes inside a frame are rejected. */
    public static WireMessage read(InputStream input) throws IOException {
        DataInputStream stream = new DataInputStream(input);
        int length = stream.readInt();
        if (length < MIN_FRAME_BYTES || length > MAX_FRAME_BYTES) { throw new IOException("Invalid frame length"); }
        byte[] bytes = new byte[length];
        stream.readFully(bytes);
        DataInputStream body = new DataInputStream(new ByteArrayInputStream(bytes));
        if (body.readInt() != WIRE_VERSION) { throw new IOException("Unsupported wire version"); }
        int kind = body.readUnsignedByte();
        WireMessage result;
        try {
            switch (kind) {
                case WireMessage.HELLO: {
                    String session = string(body), player = string(body), token = string(body);
                    result = WireMessage.hello(session, player, token,
                            new Handshake(body.readInt(), string(body), string(body)));
                    break;
                }
                case WireMessage.READY: result = WireMessage.ready(string(body), string(body)); break;
                case WireMessage.COMMAND: result = WireMessage.command(command(body)); break;
                case WireMessage.ORDERED: result = WireMessage.ordered(new OrderedCommand(body.readLong(), command(body))); break;
                case WireMessage.CHECKSUM: {
                    String session = string(body), player = string(body);
                    result = WireMessage.checksum(session, player, body.readLong(), string(body));
                    break;
                }
                case WireMessage.ERROR: result = WireMessage.error(string(body)); break;
                case WireMessage.CHOICE: case WireMessage.CONFIRMED_CHOICE: case WireMessage.CHOICE_WAIT: {
                    String session = string(body), player = string(body);
                    long action = body.readLong(), choice = body.readLong();
                    int size = body.readInt();
                    if (size < 0 || size > Command.MAX_PAYLOAD_BYTES || size > body.available()) {
                        throw new IOException("Invalid choice payload length");
                    }
                    byte[] payload = new byte[size]; body.readFully(payload);
                    result = WireMessage.choice(kind, new PlayerChoice(session, player, action, choice, payload)); break;
                }
                default: throw new IOException("Unknown message type");
            }
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid message fields", invalid);
        }
        if (body.available() != 0) { throw new IOException("Trailing bytes inside frame"); }
        return result;
    }
    private static void identity(DataOutputStream out, WireMessage message) throws IOException {
        string(out, message.getSessionId()); string(out, message.getPlayerId());
    }
    private static void command(DataOutputStream out, Command command) throws IOException {
        string(out, command.getSessionId()); string(out, command.getPlayerId());
        out.writeLong(command.getClientSequence()); string(out, command.getType());
        byte[] payload = command.getPayload();
        out.writeInt(payload.length); out.write(payload);
    }
    private static Command command(DataInputStream in) throws IOException {
        String session = string(in), player = string(in);
        long sequence = in.readLong();
        String type = string(in);
        int length = in.readInt();
        if (length < 0 || length > Command.MAX_PAYLOAD_BYTES || length > in.available()) {
            throw new IOException("Invalid command payload length");
        }
        byte[] payload = new byte[length]; in.readFully(payload);
        return new Command(session, player, sequence, type, payload);
    }
    private static void string(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > Command.MAX_ID_BYTES) { throw new IOException("Invalid string length"); }
        out.writeInt(bytes.length); out.write(bytes);
    }
    private static String string(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 1 || length > Command.MAX_ID_BYTES || length > in.available()) { throw new IOException("Invalid string length"); }
        byte[] bytes = new byte[length]; in.readFully(bytes);
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) { throw new IOException("Invalid UTF-8", invalid); }
    }
}
