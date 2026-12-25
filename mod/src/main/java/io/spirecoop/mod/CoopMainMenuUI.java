package io.spirecoop.mod;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.helpers.FontHelper;
import io.spirecoop.core.Checksums;
import io.spirecoop.transport.NativeRunRelay;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Native Main Menu entry ("CO-OP MULTIPLAYER [F7]") launching the STS2-aligned native STS1
 * co-op session ({@link NativeRunRelay} + {@link NativeCoopSession}) directly into STS1's genuine
 * Act 1-4 dungeon screens (DungeonMapScreen, ShopScreen, CampfireUI, TreasureRoom, AbstractEvent,
 * CombatRewardScreen) with two-tier RNG, CombatStateSynchronizer, multi-queue combat, and
 * isolated saves. Disabled automatically during isolated automated harnesses.
 */
final class CoopMainMenuUI {
    private static final String INVITE_PREFIX = "SPIRECOOP2|";
    private static final AbstractPlayer.PlayerClass[] CLASSES = {
            AbstractPlayer.PlayerClass.IRONCLAD,
            AbstractPlayer.PlayerClass.THE_SILENT,
            AbstractPlayer.PlayerClass.DEFECT,
            AbstractPlayer.PlayerClass.WATCHER
    };
    private static final String[] CLASS_LABELS = {"Ironclad", "The Silent", "Defect", "Watcher"};

    private boolean panelOpen;
    private int classIdx = 0;
    private int playerCount = 2;
    private int ascensionLevel = 0;
    private int hostPort = 17777;
    private boolean lanBind = true;

    private int joinSlotIdx = 1; // 1=B, 2=C, 3=D
    private String joinHost = "127.0.0.1";
    private int joinPort = 17777;
    private String joinSession = "";
    private String joinToken = "";
    private List<String> joinRoster = Arrays.asList("A", "B");
    private long joinSeed = 0L;
    private int joinAscension = 0;

    private boolean waitingForParty;
    private String inviteBanner = "";
    private String statusMessage = "";
    private Thread hostRelayThread;

    private Texture pixel;
    private BitmapFont font;
    private final List<Button> buttons = new ArrayList<Button>();

    private static final class Button {
        final float x, y, w, h;
        final String label;
        final boolean enabled, highlighted;
        final Runnable onClick;
        Button(float x, float y, float w, float h, String label, boolean enabled, boolean highlighted, Runnable onClick) {
            this.x = x; this.y = y; this.w = w; this.h = h;
            this.label = label; this.enabled = enabled; this.highlighted = highlighted; this.onClick = onClick;
        }
    }

    CoopMainMenuUI(CoopRunArena unusedLegacyArena) {
    }

    private boolean isMainMenuAvailable() {
        if (System.getProperty("spirecoop.harness") != null
                || System.getProperty("spirecoop.mqArena") != null
                || System.getProperty("spirecoop.coopRun") != null) {
            return false;
        }
        if (CoopRunArena.isActive()) { return false; }
        return CardCrawlGame.mode == CardCrawlGame.GameMode.CHAR_SELECT && CardCrawlGame.mainMenuScreen != null;
    }

    void tick() {
        if (!isMainMenuAvailable() || Gdx.input == null) {
            return;
        }
        // Auto-enter genuine vanilla STS1 dungeon the instant all peers finish handshake!
        NativeCoopSession active = NativeCoopSession.get();
        if (waitingForParty && active != null && active.isRelayReady() && !active.isDungeonLaunched()) {
            waitingForParty = false;
            panelOpen = false;
            active.launchNativeDungeon(CLASSES[classIdx]);
            return;
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.F7)) {
            panelOpen = !panelOpen;
            return;
        }
        if (panelOpen && Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE)) {
            if (waitingForParty) {
                cancelPendingSession();
            } else {
                panelOpen = false;
            }
            return;
        }
        if (Gdx.input.justTouched()) {
            float mx = Gdx.input.getX() / (float) Gdx.graphics.getWidth();
            float my = 1.0f - Gdx.input.getY() / (float) Gdx.graphics.getHeight();
            for (Button b : new ArrayList<Button>(buttons)) {
                if (b.enabled && mx >= b.x && mx <= b.x + b.w && my >= b.y && my <= b.y + b.h) {
                    b.onClick.run();
                    return;
                }
            }
        }
    }

    void render(SpriteBatch batch) {
        if (!isMainMenuAvailable()) { return; }
        ensureGraphics();
        buttons.clear();
        float w = Settings.WIDTH, h = Settings.HEIGHT;
        if (!panelOpen) {
            addButton(0.75f, 0.05f, 0.22f, 0.075f, "CO-OP MULTIPLAYER [F7]", true, true, new Runnable() {
                @Override public void run() { panelOpen = true; }
            });
            renderButtons(batch, w, h);
            return;
        }

        batch.setColor(new Color(0.02f, 0.03f, 0.06f, 0.94f));
        batch.draw(pixel, w * 0.08f, h * 0.08f, w * 0.84f, h * 0.84f);
        batch.setColor(Color.WHITE);
        text(batch, "Spire Co-op  (STS2-Aligned Native STS1 Screens | 2-4 Players | Act 1-4 All-Players 3-Key Rule)",
                w * 0.11f, h * 0.88f, new Color(0.95f, 0.78f, 0.4f, 1));

        // Top row: My Character Class selector (used by both Host and Joiners)
        text(batch, "MY CHARACTER:", w * 0.11f, h * 0.81f, Color.WHITE);
        for (int i = 0; i < CLASSES.length; i++) {
            final int idx = i;
            addButton(0.24f + i * 0.16f, 0.76f, 0.15f, 0.065f, CLASS_LABELS[i], !waitingForParty, classIdx == idx, new Runnable() {
                @Override public void run() { classIdx = idx; }
            });
        }

        if (waitingForParty) {
            text(batch, "WAITING FOR TEAMMATES TO CONNECT...", w * 0.11f, h * 0.64f, Color.LIME);
            if (!inviteBanner.isEmpty()) {
                text(batch, "Invite copied to clipboard (send to teammates):", w * 0.11f, h * 0.57f, Color.GOLD);
                text(batch, inviteBanner, w * 0.11f, h * 0.52f, Color.WHITE);
            }
            addButton(0.11f, 0.36f, 0.28f, 0.075f, "Cancel & Close Room", true, false, new Runnable() {
                @Override public void run() { cancelPendingSession(); }
            });
            renderButtons(batch, w, h);
            return;
        }

        // Left column: HOST NATIVE CO-OP ROOM
        text(batch, "HOST NATIVE CO-OP ROOM (Player A)", w * 0.11f, h * 0.69f, new Color(0.55f, 0.85f, 1, 1));
        addButton(0.11f, 0.58f, 0.34f, 0.07f, "Party Size: " + playerCount + "P (" + rosterCsv(playerCount) + ")", true, false, new Runnable() {
            @Override public void run() { playerCount = (playerCount >= 4) ? 2 : playerCount + 1; }
        });
        addButton(0.11f, 0.495f, 0.165f, 0.065f, "Ascension: A" + ascensionLevel, true, ascensionLevel > 0, new Runnable() {
            @Override public void run() { ascensionLevel = (ascensionLevel >= 20) ? 0 : ascensionLevel + 1; }
        });
        addButton(0.285f, 0.495f, 0.165f, 0.065f, "Asc -1 / A0", true, false, new Runnable() {
            @Override public void run() { ascensionLevel = (ascensionLevel <= 0) ? 20 : ascensionLevel - 1; }
        });
        addButton(0.11f, 0.41f, 0.34f, 0.065f, "Network: " + (lanBind ? "LAN (0.0.0.0)" : "Local (127.0.0.1)") + " :" + hostPort,
                true, false, new Runnable() {
            @Override public void run() {
                if (lanBind) { lanBind = false; }
                else { lanBind = true; hostPort = hostPort >= 17779 ? 17777 : hostPort + 1; }
            }
        });
        text(batch, "100% Native STS1 Map/Shop/Campfire/Events | Isolated Saves", w * 0.11f, h * 0.37f, Color.LIGHT_GRAY);
        addButton(0.11f, 0.25f, 0.34f, 0.085f, "HOST NATIVE CO-OP", true, true, new Runnable() {
            @Override public void run() { hostNativeRoom(); }
        });

        // Right column: JOIN NATIVE CO-OP ROOM
        text(batch, "JOIN NATIVE CO-OP ROOM", w * 0.53f, h * 0.69f, new Color(0.55f, 0.95f, 0.72f, 1));
        final String[] slots = {"B", "C", "D"};
        addButton(0.53f, 0.58f, 0.34f, 0.07f, "My Slot: Player " + slots[joinSlotIdx - 1], true, false, new Runnable() {
            @Override public void run() { joinSlotIdx = (joinSlotIdx >= 3) ? 1 : joinSlotIdx + 1; }
        });
        addButton(0.53f, 0.495f, 0.34f, 0.07f, "Paste SPIRECOOP2 Invite", true, false, new Runnable() {
            @Override public void run() { pasteInvite(); }
        });
        String inviteSummary = joinSession.isEmpty()
                ? "Ask Host to click HOST NATIVE CO-OP and send you the invite."
                : ("Target: " + joinHost + ":" + joinPort + "  Party:" + joinRoster.size() + "P  A" + joinAscension);
        text(batch, inviteSummary, w * 0.53f, h * 0.45f, Color.LIGHT_GRAY);
        addButton(0.53f, 0.25f, 0.34f, 0.085f, "CONNECT & JOIN", !joinSession.isEmpty(), !joinSession.isEmpty(), new Runnable() {
            @Override public void run() { joinNativeRoom(slots[joinSlotIdx - 1]); }
        });

        addButton(0.73f, 0.12f, 0.16f, 0.065f, "[ESC] Close", true, false, new Runnable() {
            @Override public void run() { panelOpen = false; }
        });
        if (!statusMessage.isEmpty()) {
            text(batch, statusMessage, w * 0.11f, h * 0.16f, Color.GOLD);
        }
        renderButtons(batch, w, h);
    }

    private void hostNativeRoom() {
        try {
            final String session = UUID.randomUUID().toString().replace("-", "");
            final String token = UUID.randomUUID().toString().replace("-", "");
            final List<String> roster = rosterList(playerCount);
            final String contentHash = liveContentHash();
            final String bindAddr = lanBind ? "0.0.0.0" : "127.0.0.1";
            final long seed = System.currentTimeMillis();
            final Path runDir = Paths.get("spirecoop-saves", "native-" + session.substring(0, 8));
            Files.createDirectories(runDir);
            final Path portFile = runDir.resolve("port.txt");
            Files.deleteIfExists(portFile);

            hostRelayThread = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        NativeRunRelay.run(portFile, bindAddr, hostPort, session, token, contentHash, roster, true);
                    } catch (Throwable ignored) { }
                }
            }, "spirecoop-native-relay");
            hostRelayThread.setDaemon(true);
            hostRelayThread.start();

            long deadline = System.currentTimeMillis() + 5000;
            while (!Files.exists(portFile) || Files.size(portFile) == 0) {
                if (System.currentTimeMillis() > deadline) {
                    throw new IllegalStateException("Host NativeRunRelay failed to bind port " + hostPort);
                }
                Thread.sleep(25);
            }
            int actualPort = Integer.parseInt(new String(Files.readAllBytes(portFile), StandardCharsets.UTF_8).trim());
            String advertisedHost = lanBind ? localLanAddress() : "127.0.0.1";
            inviteBanner = INVITE_PREFIX + advertisedHost + "|" + actualPort + "|" + session + "|" + token
                    + "|" + rosterCsv(playerCount) + "|" + seed + "|" + ascensionLevel;
            if (Gdx.app != null && Gdx.app.getClipboard() != null) {
                Gdx.app.getClipboard().setContents(inviteBanner);
            }
            NativeCoopSession.start(session, "A", roster, seed, ascensionLevel,
                    "127.0.0.1", actualPort, token, contentHash);
            final Thread relayRef = hostRelayThread;
            NativeCoopSession.setStopHook(new Runnable() {
                @Override public void run() {
                    if (relayRef != null) { relayRef.interrupt(); }
                    if (hostRelayThread == relayRef) { hostRelayThread = null; }
                }
            });
            waitingForParty = true;
            statusMessage = "";
        } catch (Throwable err) {
            statusMessage = "Host failed: " + err.getMessage();
        }
    }

    private void pasteInvite() {
        if (Gdx.app == null || Gdx.app.getClipboard() == null) {
            statusMessage = "Clipboard unavailable.";
            return;
        }
        String raw = Gdx.app.getClipboard().getContents();
        if (raw == null || !raw.trim().startsWith(INVITE_PREFIX)) {
            statusMessage = "Clipboard does not contain a valid SPIRECOOP2| invite.";
            return;
        }
        String[] parts = raw.trim().substring(INVITE_PREFIX.length()).split("\\|", -1);
        if (parts.length < 7) {
            statusMessage = "Incomplete SPIRECOOP2 invite string.";
            return;
        }
        try {
            joinHost = parts[0].trim();
            joinPort = Integer.parseInt(parts[1].trim());
            if (joinPort < 1 || joinPort > 65535) {
                throw new IllegalArgumentException("Port out of range: " + joinPort);
            }
            joinSession = parts[2].trim();
            joinToken = parts[3].trim();
            joinRoster = Arrays.asList(parts[4].trim().split(",", -1));
            if (joinRoster.size() < 2 || joinRoster.size() > 4) {
                throw new IllegalArgumentException("Invalid party size in invite: " + joinRoster.size());
            }
            joinSeed = Long.parseLong(parts[5].trim());
            joinAscension = Integer.parseInt(parts[6].trim());
            statusMessage = "Invite parsed! Ready to join " + joinHost + ":" + joinPort;
        } catch (Exception err) {
            statusMessage = "Malformed invite: " + err.getMessage();
        }
    }

    private void joinNativeRoom(String slot) {
        try {
            if (!joinRoster.contains(slot)) {
                statusMessage = "Slot " + slot + " is not in room roster (" + joinRoster + ")";
                return;
            }
            inviteBanner = "";
            NativeCoopSession.start(joinSession, slot, joinRoster, joinSeed, joinAscension,
                    joinHost, joinPort, joinToken, liveContentHash());
            waitingForParty = true;
            statusMessage = "";
        } catch (Throwable err) {
            statusMessage = "Join failed: " + err.getMessage();
        }
    }

    private void cancelPendingSession() {
        waitingForParty = false;
        inviteBanner = "";
        NativeCoopSession.stop();
        if (hostRelayThread != null) {
            hostRelayThread.interrupt();
            hostRelayThread = null;
        }
    }

    private static String liveContentHash() {
        return Checksums.sha256(("spirecoop-native-sts2/v1|" + io.spirecoop.transport.RunWire.MOD_VERSION).getBytes(StandardCharsets.UTF_8));
    }

    private static String localLanAddress() {
        try { return InetAddress.getLocalHost().getHostAddress(); }
        catch (Exception ignored) { return "127.0.0.1"; }
    }

    private static String rosterCsv(int n) {
        return n == 2 ? "A,B" : n == 3 ? "A,B,C" : "A,B,C,D";
    }

    private static List<String> rosterList(int n) {
        return Arrays.asList(rosterCsv(n).split(",", -1));
    }

    private void addButton(float x, float y, float w, float h, String label, boolean enabled, boolean highlighted, Runnable onClick) {
        buttons.add(new Button(x, y, w, h, label, enabled, highlighted, onClick));
    }

    private void renderButtons(SpriteBatch batch, float w, float h) {
        float mx = Gdx.input.getX() / (float) Gdx.graphics.getWidth();
        float my = 1.0f - Gdx.input.getY() / (float) Gdx.graphics.getHeight();
        for (Button b : buttons) {
            boolean hover = b.enabled && mx >= b.x && mx <= b.x + b.w && my >= b.y && my <= b.y + b.h;
            Color bg = !b.enabled ? new Color(0.11f, 0.13f, 0.17f, 1)
                    : b.highlighted ? new Color(0.22f, 0.44f, 0.30f, 1)
                    : hover ? new Color(0.24f, 0.34f, 0.52f, 1)
                    : new Color(0.15f, 0.21f, 0.34f, 1);
            batch.setColor(bg);
            batch.draw(pixel, w * b.x, h * b.y, w * b.w, h * b.h);
            batch.setColor(Color.WHITE);
            text(batch, b.label, w * (b.x + 0.012f), h * (b.y + b.h * 0.68f), b.enabled ? Color.WHITE : Color.GRAY);
        }
    }

    private void ensureGraphics() {
        if (pixel == null) {
            Pixmap map = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
            map.setColor(Color.WHITE);
            map.fill();
            pixel = new Texture(map);
            map.dispose();
            font = FontHelper.tipBodyFont != null ? FontHelper.tipBodyFont : new BitmapFont();
        }
    }

    private void text(SpriteBatch batch, String value, float x, float y, Color color) {
        FontHelper.renderFontLeftTopAligned(batch, font, value, x, y, color);
    }
}
