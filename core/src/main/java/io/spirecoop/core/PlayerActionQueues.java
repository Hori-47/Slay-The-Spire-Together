package io.spirecoop.core;

import java.io.*;
import java.util.*;

/** Deterministic scheduling model. Only confirmed lifecycle events mutate it.
 * This is NOT the game adapter, transport authentication, or a game-state checksum.
 * Local animation completion must never generate independent replica decisions.
 */
public final class PlayerActionQueues {
    public enum Kind { ENQUEUE, BEGIN, PAUSE, RESUME, COMPLETE, END_COMBAT }
    public enum State { READY, RUNNING, WAITING_CHOICE, COMPLETE, CANCELLED }
    public static final class Event {
        public final long sequence, combat, action, choice;
        public final Kind kind;
        public final String choiceOwner;
        public final Command command;
        public final PlayerChoice selection;
        private Event(long sequence, long combat, Kind kind, long action, long choice,
                      String owner, Command command, PlayerChoice selection) {
            if(sequence<1 || combat<1) throw new IllegalArgumentException("Positive event and combat IDs required");
            this.sequence=sequence; this.combat=combat; this.kind=kind; this.action=action;
            this.choice=choice; choiceOwner=owner; this.command=command; this.selection=selection;
        }
        public static Event enqueue(long seq,long combat,Command command) {
            if(command==null) throw new IllegalArgumentException("Missing intent");
            return new Event(seq,combat,Kind.ENQUEUE,seq,0,null,command,null);
        }
        public static Event transition(long seq,long combat,Kind kind,long action) {
            if(kind!=Kind.BEGIN && kind!=Kind.COMPLETE && kind!=Kind.END_COMBAT) throw new IllegalArgumentException("Not a simple transition");
            if(kind==Kind.END_COMBAT ? action!=0 : action<1) throw new IllegalArgumentException("Invalid action ID");
            return new Event(seq,combat,kind,action,0,null,null,null);
        }
        public static Event pause(long seq,long combat,long action,long choice,String owner) {
            if(action<1 || choice<1) throw new IllegalArgumentException("Invalid choice ID");
            return new Event(seq,combat,Kind.PAUSE,action,choice,Command.checkedIdentifier(owner,"choice owner"),null,null);
        }
        public static Event resume(long seq,long combat,PlayerChoice result) {
            if(result==null) throw new IllegalArgumentException("Missing choice result");
            return new Event(seq,combat,Kind.RESUME,result.getActionSequence(),result.getChoiceId(),result.getPlayerId(),null,result);
        }
        byte[] bytes() {
            try {
                ByteArrayOutputStream b=new ByteArrayOutputStream(); DataOutputStream out=new DataOutputStream(b);
                out.writeLong(sequence);out.writeLong(combat);out.writeUTF(kind.name());out.writeLong(action);out.writeLong(choice);
                out.writeUTF(choiceOwner==null ? "" : choiceOwner);
                writeBytes(out,command==null ? new byte[0] : command.canonicalBytes());
                out.writeUTF(selection==null ? "" : selection.getSessionId());
                writeBytes(out,selection==null ? new byte[0] : selection.getPayload());out.flush();return b.toByteArray();
            } catch(IOException impossible){throw new IllegalStateException(impossible);}
        }
    }
    private static final class Entry {
        final long id; final Command command;
        long priority, choice; String choiceOwner=""; State state=State.READY;
        Entry(Event event){id=event.sequence;priority=id;command=event.command;}
    }
    private final String session;
    private final long combat;
    private final int limit;
    private final TreeMap<String,ArrayDeque<Entry>> queues=new TreeMap<String,ArrayDeque<Entry>>();
    private final Map<String,Long> clientSequences=new TreeMap<String,Long>();
    private final LinkedHashMap<Long,Entry> actions=new LinkedHashMap<Long,Entry>();
    private final LinkedHashMap<Long,byte[]> journal=new LinkedHashMap<Long,byte[]>();
    private long accepted,running;
    private int journalBytes;
    private boolean ended;
    public PlayerActionQueues(String session,long combat,Collection<String> roster,int maxEvents){
        this.session=Command.checkedIdentifier(session,"session");
        if(combat<1 || roster==null || roster.size()<2 || roster.size()>4 || maxEvents<1 || maxEvents>65536)
            throw new IllegalArgumentException("Invalid battle, roster or event limit");
        this.combat=combat;limit=maxEvents;
        for(String owner:roster){
            Command.checkedIdentifier(owner,"player");
            if(queues.put(owner,new ArrayDeque<Entry>())!=null) throw new IllegalArgumentException("Duplicate player");
            clientSequences.put(owner,0L);
        }
    }
    /** Rejects malformed/out-of-order events before any state mutation; exact retry returns false. */
    public synchronized boolean apply(Event event){
        if(event==null || event.combat!=combat) throw new ProtocolException("Wrong combat generation");
        byte[] encoded=event.bytes(), previous=journal.get(event.sequence);
        if(previous!=null){if(!Arrays.equals(previous,encoded))throw new ProtocolException("Conflicting retry");return false;}
        if(ended || event.sequence!=accepted+1) throw new ProtocolException("Closed combat or event gap");
        if(journal.size()>=limit || journalBytes+encoded.length>16*1024*1024) throw new ProtocolException("Bounded journal full");
        Entry entry=actions.get(event.action);
        switch(event.kind){
            case ENQUEUE:
                Command c=event.command;
                if(!session.equals(c.getSessionId()) || !queues.containsKey(c.getPlayerId())
                        || c.getClientSequence()!=clientSequences.get(c.getPlayerId())+1) throw new ProtocolException("Invalid player intent");
                entry=new Entry(event);actions.put(entry.id,entry);queues.get(c.getPlayerId()).addLast(entry);
                clientSequences.put(c.getPlayerId(),c.getClientSequence());break;
            case BEGIN:
                if(entry==null || nextReadyAction()!=entry.id) throw new ProtocolException("Action is not the next ready head");
                running=entry.id;entry.state=State.RUNNING;break;
            case PAUSE:
                requireRunning(entry);
                if(event.choice!=entry.choice+1 || !queues.containsKey(event.choiceOwner)) throw new ProtocolException("Invalid waiting point");
                entry.choice=event.choice;entry.choiceOwner=event.choiceOwner;entry.state=State.WAITING_CHOICE;running=0;break;
            case RESUME:
                if(entry==null || entry.state!=State.WAITING_CHOICE || entry.choice!=event.choice
                        || !entry.choiceOwner.equals(event.choiceOwner) || !session.equals(event.selection.getSessionId()))
                    throw new ProtocolException("Choice does not match paused action");
                entry.priority=event.sequence;entry.state=State.READY;break;
            case COMPLETE:
                requireRunning(entry);queues.get(entry.command.getPlayerId()).removeFirst();entry.state=State.COMPLETE;running=0;break;
            case END_COMBAT:
                if(running!=0) throw new ProtocolException("End combat requires an execution boundary");
                for(Entry e:actions.values())if(e.state!=State.COMPLETE)e.state=State.CANCELLED;
                for(ArrayDeque<Entry> queue:queues.values())queue.clear();ended=true;break;
            default: throw new ProtocolException("Unknown event");
        }
        journal.put(event.sequence,encoded);journalBytes+=encoded.length;accepted=event.sequence;return true;
    }
    private void requireRunning(Entry entry){
        if(entry==null || running!=entry.id || entry.state!=State.RUNNING) throw new ProtocolException("Action is not executing");
    }
    /** Host-side candidate only. Replicas begin solely on a confirmed BEGIN event. */
    public synchronized long nextReadyAction(){
        if(running!=0 || ended)return 0;
        Entry best=null;
        for(ArrayDeque<Entry> queue:queues.values()){
            Entry head=queue.peekFirst();
            if(head!=null && head.state==State.READY && (best==null || head.priority<best.priority))best=head;
        }
        return best==null ? 0 : best.id;
    }
    public synchronized State state(long action){Entry e=actions.get(action);if(e==null)throw new IllegalArgumentException("Unknown action");return e.state;}
    public synchronized long acceptedEvent(){return accepted;}
    /** Scheduler only: includes pending choices, payload history and queues, NOT the game state. */
    public synchronized byte[] canonicalBytes(){
        try{
            ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(b);
            out.writeUTF("player-action-queues/v1");out.writeUTF(session);out.writeLong(combat);out.writeInt(limit);
            out.writeLong(accepted);out.writeLong(running);out.writeBoolean(ended);out.writeInt(queues.size());
            for(String owner:queues.keySet()){
                out.writeUTF(owner);out.writeLong(clientSequences.get(owner));out.writeInt(queues.get(owner).size());
                for(Entry e:queues.get(owner))out.writeLong(e.id);
            }
            out.writeInt(actions.size());
            for(Entry e:actions.values()){
                out.writeLong(e.id);out.writeLong(e.priority);out.writeUTF(e.state.name());out.writeLong(e.choice);out.writeUTF(e.choiceOwner);
            }
            out.writeInt(journal.size());for(byte[] bytes:journal.values())writeBytes(out,bytes);
            out.flush();return b.toByteArray();
        }catch(IOException impossible){throw new IllegalStateException(impossible);}
    }
    private static void writeBytes(DataOutputStream out,byte[] bytes)throws IOException{out.writeInt(bytes.length);out.write(bytes);}
}
