package io.spirecoop.mod;

import io.spirecoop.core.*;
import io.spirecoop.transport.*;
import java.util.*;

/** Game-thread controller shared by manual and automatic sandbox clients. */
final class NetworkCombatSession implements AutoCloseable {
    final VanillaCombatAdapter game = new VanillaCombatAdapter();
    final String owner = System.getProperty("spirecoop.networkPlayer");
    final String session = System.getProperty("spirecoop.networkSession");
    final ActionPump pump = new ActionPump(session, game);
    final List<String> hashes = new ArrayList<String>();
    private final FramePeer peer;
    private long submitted, acknowledged, committed, reportedChoice;
    private boolean ready, proposalPending, choiceSubmitted, finishSent, finished;
    NetworkCombatSession() {
        if (!"A".equals(owner) && !"B".equals(owner)) { throw new IllegalArgumentException("Invalid owner"); }
        peer = new FramePeer(Integer.parseInt(System.getProperty("spirecoop.networkPort")), session, owner,
                System.getProperty("spirecoop.networkToken"), System.getProperty("spirecoop.runtimeHash"));
    }
    void tick() {
        WireMessage message;
        while ((message = peer.poll()) != null) {
            switch (message.getKind()) {
                case WireMessage.READY:
                    require(session.equals(message.getSessionId()), "Session mismatch");
                    if ("done".equals(message.getPlayerId())) { require(finishSent, "Unexpected finish"); finished = true; }
                    else { require(owner.equals(message.getPlayerId()) && !ready, "Invalid ready"); ready = true; }
                    break;
                case WireMessage.ORDERED:
                    pump.submit(message.getOrdered());
                    if (owner.equals(message.getOrdered().getCommand().getPlayerId())) { proposalPending = false; }
                    break;
                case WireMessage.CONFIRMED_CHOICE: pump.submitChoice(message.getChoice()); break;
                case WireMessage.CHECKSUM:
                    require(session.equals(message.getSessionId()) && "relay".equals(message.getPlayerId())
                            && message.getSequence() == committed + 1 && message.getSequence() <= acknowledged
                            && hashes.get((int)message.getSequence()-1).equals(message.getHash()), "Completed game state diverged");
                    committed = message.getSequence(); break;
                default: throw new IllegalStateException("Unexpected frame");
            }
        }
        if (finished) { return; }
        if (ready && !game.started() && "A".equals(owner) && !proposalPending && pump.getAcceptedSequence()==0) {
            send("START_BATTLE",new byte[0]);
        }
        pump.tick();
        ActionPump.PendingChoice choice = pump.getPendingChoice();
        if (choice != null && choice.getActionSequence() != reportedChoice) {
            reportedChoice = choice.getActionSequence(); choiceSubmitted = false;
            peer.send(WireMessage.choice(WireMessage.CHOICE_WAIT,
                    new PlayerChoice(session, choice.getOwnerId(), reportedChoice, choice.getChoiceId(), new byte[0])));
        }
        for (ActionPump.Completion completion : pump.completionsAfter(acknowledged)) {
            StateTraceRecorder.record(game,completion.getSequence(),completion.getStateHash());
            hashes.add(completion.getStateHash()); acknowledged = completion.getSequence();
            peer.send(WireMessage.checksum(session, owner, acknowledged, completion.getStateHash()));
        }
        if (game.finished() && committed == acknowledged && !finishSent) {
            peer.send(WireMessage.ready(session, owner)); finishSent = true;
        }
    }
    boolean canAct() { return ready && game.started() && !proposalPending && !game.finished() && game.alive(owner) && !game.ended(owner)
            && pump.getAcceptedSequence() == acknowledged && acknowledged == committed; }
    boolean choosing() { ActionPump.PendingChoice choice = pump.getPendingChoice();
        return choice != null && owner.equals(choice.getOwnerId()) && !choiceSubmitted; }
    boolean play(String card) {
        if (choosing()) {
            if (!game.handIds(owner).contains(card)) { return false; }
            ActionPump.PendingChoice choice = pump.getPendingChoice();
            peer.send(WireMessage.choice(WireMessage.CHOICE,
                    new PlayerChoice(session, owner, choice.getActionSequence(), choice.getChoiceId(), VanillaCombatAdapter.cardPayload(card))));
            choiceSubmitted = true; return true;
        }
        if (!canAct() || !game.canPlay(owner, card)) { return false; }
        send("PLAY_CARD", game.playPayload(owner, card)); return true;
    }
    void endTurn() { if (canAct()) { send("END_TURN", new byte[0]); } }
    private void send(String type, byte[] payload) {
        peer.send(WireMessage.command(new Command(session, owner, ++submitted, type, payload))); proposalPending = true;
    }
    void automaticInput() {
        if (choosing()) { play(game.handIds(owner).get(0)); return; }
        // Deterministic pilot: A acts first, then B; manual input is not turn-locked this way.
        if (!canAct() || ("B".equals(owner) && !game.ended("A"))) { return; }
        String card = game.automaticCard(owner);
        if (card == null) { endTurn(); } else { play(card); }
    }
    long committed() { return committed; }
    boolean finished() { return finished; }
    String state() { return finished ? (game.won() ? "胜利" : "全队倒下") : !ready ? "等待队友连接" : choosing() ? "选择一张手牌弃置"
            : !game.alive(owner) ? "已倒下，等待队友" : game.ended(owner) ? "已结束回合，等待队友" : canAct() ? "请选择手牌" : "正在同步与结算"; }
    private static void require(boolean value, String message) { if (!value) { throw new IllegalStateException(message); } }
    public void close() { peer.close(); }
}
