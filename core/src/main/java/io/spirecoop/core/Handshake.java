package io.spirecoop.core;

/** Exact compatibility gate. The adapter must hash its actual game/mod content manifest. */
public final class Handshake {
    public static final int PROTOCOL_VERSION = 1;

    private final int protocolVersion;
    private final String modVersion;
    private final String contentHash;

    public Handshake(int protocolVersion, String modVersion, String contentHash) {
        if (protocolVersion < 1) {
            throw new IllegalArgumentException("protocolVersion must be positive");
        }
        this.protocolVersion = protocolVersion;
        this.modVersion = Command.checkedIdentifier(modVersion, "modVersion");
        if (contentHash == null || !contentHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("contentHash must be a lowercase SHA-256 hex digest");
        }
        this.contentHash = contentHash;
    }

    public int getProtocolVersion() { return protocolVersion; }
    public String getModVersion() { return modVersion; }
    public String getContentHash() { return contentHash; }

    public void requireCompatible(Handshake remote) {
        if (remote == null || protocolVersion != PROTOCOL_VERSION
                || remote.protocolVersion != protocolVersion) {
            throw new ProtocolException("Unsupported or mismatched protocol version");
        }
        if (!modVersion.equals(remote.modVersion)) {
            throw new ProtocolException("Mod version mismatch");
        }
        if (!contentHash.equals(remote.contentHash)) {
            throw new ProtocolException("Game/content manifest mismatch");
        }
    }
}
