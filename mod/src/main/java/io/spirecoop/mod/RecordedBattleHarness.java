package io.spirecoop.mod;

import io.spirecoop.core.*;
import io.spirecoop.transport.*;
import com.google.gson.GsonBuilder;
import com.megacrit.cardcrawl.core.Settings;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Replays a complete bounded battle recording twice without rendering the arena. */
final class RecordedBattleHarness {
    private Path root;
    private VanillaCombatAdapter game;
    private ActionPump pump;
    private final List<WireMessage> records = new ArrayList<WireMessage>();
    private final List<String> expected = new ArrayList<String>();
    private final List<String> checks = new ArrayList<String>();
    private int frames, round;
    private long checked;
    private boolean done;
    private boolean oldFast;
    private boolean cancellationQueued;
    private long lastPlayerSequence;
    private String cancelledHash;
    private String beforeCancellation;
    void tick() {
        if (done || !"sandbox".equals(System.getProperty("spirecoop.replayKind"))) { return; }
        try {
            if (++frames == 1) {
                root = IsolatedRuntime.require(); oldFast=Settings.FAST_MODE;
                Settings.FAST_MODE=Boolean.parseBoolean(System.getProperty("spirecoop.fastMode","false")); load();
            }
            if (frames < 30) { return; }
            if (frames > 18000) { throw new IllegalStateException("Replay frame limit"); }
            if (pump == null) {
                game = new VanillaCombatAdapter(); pump = new ActionPump(System.getProperty("spirecoop.networkSession"),game);
                for (WireMessage record : records) {
                    if (record.getKind() == WireMessage.ORDERED) { pump.submit(record.getOrdered()); }
                    else { pump.submitChoice(record.getChoice()); }
                }
            }
            pump.tick();
            for (ActionPump.Completion completion : pump.completionsAfter(checked)) {
                if (completion.getSequence() <= expected.size() && !expected.get((int)completion.getSequence()-1).equals(completion.getStateHash())) {
                    throw new IllegalStateException("Replay diverged at action " + completion.getSequence());
                }
                if (completion.getSequence() > expected.size()) {
                    if (completion.getSequence() != expected.size()+1 || !game.won() || !beforeCancellation.equals(gameState())) {
                        throw new IllegalStateException("Late intent changed a finished battle");
                    }
                    if (round==0) { cancelledHash=completion.getStateHash(); }
                    else if (!cancelledHash.equals(completion.getStateHash())) { throw new IllegalStateException("Cancellation replay mismatch"); }
                }
                checked=completion.getSequence();
            }
            if (checked == expected.size()) {
                if (!game.won()) { throw new IllegalStateException("Recording ended before victory"); }
                if (!cancellationQueued) {
                    beforeCancellation=gameState();
                    pump.submit(new OrderedCommand(expected.size()+1,new Command(System.getProperty("spirecoop.networkSession"),"A",
                            lastPlayerSequence+1,"END_TURN",new byte[0])));
                    cancellationQueued=true;
                }
            }
            if (checked == expected.size()+1) {
                checks.add("Replay " + round + ": " + checked + " action hashes match; victory confirmed");
                checks.add("Late intent after victory cancelled without changing health, energy or hand");
                if (++round == 2) { finish(null); } else { pump=null; checked=0; cancellationQueued=false; }
            }
        } catch(Throwable error) { error.printStackTrace(); finish(error); }
    }
    private String gameState() { return game.health("A")+":"+game.health("B")+":"+game.enemyHealth()+":"+game.energy("A")+":"+game.energy("B")
            +":"+game.handIds("A")+":"+game.handIds("B"); }
    private void load() throws Exception {
        String session=System.getProperty("spirecoop.networkSession");
        long ordered=0;
        try (PushbackInputStream input=new PushbackInputStream(Files.newInputStream(Paths.get(System.getProperty("spirecoop.replayFile"))))) {
            int peek;
            while ((peek=input.read())!=-1) {
                input.unread(peek);
                if (records.size()+expected.size()>=10000) { throw new IOException("Recording too large"); }
                WireMessage message=BinaryCodec.read(input);
                if(message.getKind()==WireMessage.ORDERED) {
                    if(!session.equals(message.getOrdered().getCommand().getSessionId()) || message.getOrdered().getGlobalSequence()!=++ordered) { throw new IOException("Invalid action order"); }
                    records.add(message);
                    if("A".equals(message.getOrdered().getCommand().getPlayerId())) { lastPlayerSequence=message.getOrdered().getCommand().getClientSequence(); }
                } else if(message.getKind()==WireMessage.CONFIRMED_CHOICE) { records.add(message); }
                else if(message.getKind()==WireMessage.CHECKSUM) {
                    if(!session.equals(message.getSessionId()) || !"relay".equals(message.getPlayerId())
                            || message.getSequence()!=expected.size()+1 || message.getSequence()!=ordered) { throw new IOException("Invalid completion order"); }
                    expected.add(message.getHash());
                } else { throw new IOException("Unexpected recording frame"); }
            }
        }
        if(expected.isEmpty() || ordered!=expected.size()) { throw new IOException("Incomplete recording"); }
    }
    private void finish(Throwable error) {
        done=true;if(root==null){return;}
        Map<String,Object> result=new LinkedHashMap<String,Object>();
        result.put("runId",System.getProperty("spirecoop.runId"));result.put("artifactSha256",System.getProperty("spirecoop.artifactHash"));
        result.put("runtimeSha256",System.getProperty("spirecoop.runtimeHash"));result.put("scope","recorded-vanilla-battle");
        result.put("status",error==null?"passed":"failed");result.put("checks",checks);result.put("gameFrames",frames);
        result.put("completedHashes",expected);result.put("networkedCombat",false);
        result.put("fastMode",Settings.FAST_MODE); Settings.FAST_MODE=oldFast;
        if(error!=null){result.put("failure",error.toString());}
        try {
            Path temporary=root.resolve("replay-result.tmp");Files.write(temporary,new GsonBuilder().setPrettyPrinting().create().toJson(result).getBytes(StandardCharsets.UTF_8));
            Files.move(temporary,root.resolve("result-"+System.getProperty("spirecoop.runId")+".json"),StandardCopyOption.ATOMIC_MOVE);
        } catch(Exception failure){failure.printStackTrace();}
    }
}
