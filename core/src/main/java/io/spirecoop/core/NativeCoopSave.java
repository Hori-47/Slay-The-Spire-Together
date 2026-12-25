package io.spirecoop.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Isolated Host-authoritative co-op save snapshot for the STS2-aligned native STS1 run architecture.
 * Persists shared {@link RunRngSet}, every player's {@link PlayerSyncSnapshot} (including independent
 * {@link PlayerRngSet} counters, deck/relics/potions, and Ruby/Sapphire/Emerald keys), plus Act/Floor/Ascension
 * metadata with an embedded SHA-256 integrity checksum. Never touches vanilla single-player saves.
 */
public final class NativeCoopSave {
    private static final int MAGIC = 0x4E434F50; // "NCOP"
    public static final int FORMAT_VERSION = 1;

    public final long runSeed;
    public final int ascensionLevel;
    public final int actNum;
    public final int floorNum;
    public final RunRngSet runRng;
    public final List<PlayerSyncSnapshot> players;

    public NativeCoopSave(long runSeed, int ascensionLevel, int actNum, int floorNum,
                          RunRngSet runRng, List<PlayerSyncSnapshot> players) {
        if (ascensionLevel < 0 || ascensionLevel > 20) {
            throw new IllegalArgumentException("Invalid ascensionLevel: " + ascensionLevel);
        }
        if (actNum < 1 || actNum > 4 || floorNum < 0) {
            throw new IllegalArgumentException("Invalid act/floor: " + actNum + "/" + floorNum);
        }
        if (runRng == null || players == null || players.size() < 2 || players.size() > 4) {
            throw new IllegalArgumentException("Invalid runRng or players list");
        }
        this.runSeed = runSeed;
        this.ascensionLevel = ascensionLevel;
        this.actNum = actNum;
        this.floorNum = floorNum;
        this.runRng = runRng.copy();
        this.players = Collections.unmodifiableList(new ArrayList<PlayerSyncSnapshot>(players));
    }

    public boolean allPlayersHaveAllKeys() {
        return PlayerSyncSnapshot.allPlayersHaveAllKeys(players);
    }

    public byte[] toBytes() {
        try {
            ByteArrayOutputStream payload = new ByteArrayOutputStream();
            DataOutputStream pOut = new DataOutputStream(payload);
            pOut.writeInt(MAGIC);
            pOut.writeInt(FORMAT_VERSION);
            pOut.writeLong(runSeed);
            pOut.writeInt(ascensionLevel);
            pOut.writeInt(actNum);
            pOut.writeInt(floorNum);
            runRng.writeTo(pOut);
            pOut.writeInt(players.size());
            for (PlayerSyncSnapshot p : players) {
                p.writeTo(pOut);
            }
            pOut.flush();
            byte[] body = payload.toByteArray();
            String digest = Checksums.sha256(body);

            ByteArrayOutputStream framed = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(framed);
            out.writeUTF(digest);
            out.writeInt(body.length);
            out.write(body);
            out.flush();
            return framed.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static NativeCoopSave fromBytes(byte[] raw) throws IOException {
        if (raw == null || raw.length < 32 || raw.length > 256 * 1024) {
            throw new IOException("Invalid NativeCoopSave byte length");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));
        String expectedDigest = in.readUTF();
        int len = in.readInt();
        if (len < 16 || len > 256 * 1024) {
            throw new IOException("Invalid NativeCoopSave body length: " + len);
        }
        byte[] body = new byte[len];
        in.readFully(body);
        if (in.read() != -1) {
            throw new IOException("Trailing bytes in NativeCoopSave");
        }
        String actualDigest = Checksums.sha256(body);
        if (!actualDigest.equals(expectedDigest)) {
            throw new IOException("NativeCoopSave checksum mismatch (corrupted or tampered file)");
        }
        DataInputStream pIn = new DataInputStream(new ByteArrayInputStream(body));
        if (pIn.readInt() != MAGIC) {
            throw new IOException("Invalid NativeCoopSave magic");
        }
        int ver = pIn.readInt();
        if (ver != FORMAT_VERSION) {
            throw new IOException("Unsupported NativeCoopSave version: " + ver);
        }
        long seed = pIn.readLong();
        int asc = pIn.readInt();
        int act = pIn.readInt();
        int floor = pIn.readInt();
        RunRngSet rng = RunRngSet.readFrom(pIn);
        int count = pIn.readInt();
        if (count < 2 || count > 4) {
            throw new IOException("Invalid player count in NativeCoopSave: " + count);
        }
        List<PlayerSyncSnapshot> players = new ArrayList<PlayerSyncSnapshot>(count);
        for (int i = 0; i < count; i++) {
            players.add(PlayerSyncSnapshot.readFrom(pIn));
        }
        if (pIn.read() != -1) {
            throw new IOException("Trailing bytes inside NativeCoopSave body");
        }
        return new NativeCoopSave(seed, asc, act, floor, rng, players);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) { return true; }
        if (!(o instanceof NativeCoopSave)) { return false; }
        NativeCoopSave other = (NativeCoopSave) o;
        return runSeed == other.runSeed && ascensionLevel == other.ascensionLevel
                && actNum == other.actNum && floorNum == other.floorNum
                && runRng.equals(other.runRng) && players.equals(other.players);
    }

    @Override
    public int hashCode() {
        return Objects.hash(Long.valueOf(runSeed), Integer.valueOf(ascensionLevel),
                Integer.valueOf(actNum), Integer.valueOf(floorNum), runRng, players);
    }
}
