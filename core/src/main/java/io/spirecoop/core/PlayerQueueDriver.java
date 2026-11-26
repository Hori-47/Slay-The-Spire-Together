package io.spirecoop.core;

import java.io.*;
import java.util.*;

/** Bridges confirmed scheduling events to frame-driven resumable game actions.
 * Network submission never invokes the adapter. Local completion reports readiness
 * only: it does not independently select or start another player's action. */
public final class PlayerQueueDriver {
    private final PlayerActionQueues queues;
    private final ResumableActionAdapter adapter;
    private final ArrayDeque<PlayerActionQueues.Event> inbox=new ArrayDeque<PlayerActionQueues.Event>();
    private final Map<Long,Command> commands=new HashMap<Long,Command>();
    private final Set<Long> started=new HashSet<Long>();
    private final Map<Long,PlayerChoice> resumptions=new HashMap<Long,PlayerChoice>();
    private final int inboxLimit;
    private final long combat;
    private Thread gameThread;
    private long active;
    private AsyncActionAdapter.Progress observation;
    private boolean failed,ticking;
    public PlayerQueueDriver(String session,long combat,Collection<String> roster,int maxEvents,
                             int inboxLimit,ResumableActionAdapter adapter){
        if(adapter==null || inboxLimit<1)throw new IllegalArgumentException("Adapter and positive inbox limit required");
        queues=new PlayerActionQueues(session,combat,roster,maxEvents);this.adapter=adapter;this.inboxLimit=inboxLimit;this.combat=combat;
    }
    public synchronized void submit(PlayerActionQueues.Event event){
        healthy();if(event==null || event.combat!=combat || inbox.size()>=inboxLimit)throw new ProtocolException("Wrong combat, missing event or inbox full");inbox.addLast(event);
    }
    public synchronized void tick(){
        healthy();bindThread();if(ticking)throw new ProtocolException("Reentrant driver tick");ticking=true;
        try{
            PlayerActionQueues.Event e=inbox.peekFirst();
            if(e!=null){
                boolean boundary=e.kind==PlayerActionQueues.Kind.PAUSE || e.kind==PlayerActionQueues.Kind.COMPLETE;
                boolean fresh=e.sequence>queues.acceptedEvent();
                if(boundary && fresh){
                    // Only the next event may wait for animation. Invalid gaps must fail immediately.
                    if(e.sequence!=queues.acceptedEvent()+1 || e.action!=active)throw new ProtocolException("Invalid execution boundary");
                    if(observation==null || observation.getStatus()==AsyncActionAdapter.Status.RUNNING){poll();return;}
                    if(e.kind==PlayerActionQueues.Kind.PAUSE){
                        if(observation.getStatus()!=AsyncActionAdapter.Status.WAITING_CHOICE || observation.getChoiceId()!=e.choice
                                || !observation.getOwnerId().equals(e.choiceOwner))throw new ProtocolException("Local choice boundary differs");
                    }else if(observation.getStatus()!=AsyncActionAdapter.Status.COMPLETE)throw new ProtocolException("Local completion differs");
                }
                if(queues.apply(e)){
                    switch(e.kind){
                        case ENQUEUE:commands.put(e.action,e.command);break;
                        case BEGIN:
                            active=e.action;observation=null;
                            if(started.add(active))adapter.start(active,commands.get(active));
                            else {PlayerChoice choice=resumptions.remove(active);if(choice==null)throw new ProtocolException("Missing confirmed resumption");adapter.resume(active,choice);}
                            break;
                        case PAUSE:adapter.suspend(active);active=0;observation=null;break;
                        case RESUME:resumptions.put(e.action,e.selection);break;
                        case COMPLETE:adapter.finish(active);active=0;observation=null;break;
                        case END_COMBAT:adapter.cancelAll();resumptions.clear();break;
                        default:throw new ProtocolException("Unknown scheduling event");
                    }
                }
                inbox.removeFirst();return;
            }
            poll();
        }catch(RuntimeException error){failed=true;throw error;}catch(Error error){failed=true;throw error;}
        finally{ticking=false;}
    }
    private void poll(){
        if(active!=0 && (observation==null || observation.getStatus()==AsyncActionAdapter.Status.RUNNING)){
            observation=adapter.poll();if(observation==null)throw new ProtocolException("Missing adapter progress");
        }
    }
    public synchronized long acceptedEvent(){return queues.acceptedEvent();}
    public synchronized long activeAction(){return active;}
    public synchronized AsyncActionAdapter.Progress observation(){return observation;}
    /** Safe only after confirmed boundaries, with no active game action. Buffered network input is excluded. */
    public synchronized byte[] canonicalBytes(){
        healthy();bindThread();if(ticking || active!=0)throw new ProtocolException("Snapshot outside confirmed boundary");
        try{
            byte[] schedule=queues.canonicalBytes(),game=adapter.canonicalBytes();
            if(game==null)throw new ProtocolException("Missing game state");
            ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(b);
            out.writeUTF("player-queue-driver/v1");out.writeInt(schedule.length);out.write(schedule);out.writeInt(game.length);out.write(game);out.flush();return b.toByteArray();
        }catch(IOException error){failed=true;throw new IllegalStateException(error);}
        catch(RuntimeException error){failed=true;throw error;}catch(Error error){failed=true;throw error;}
    }
    private void bindThread(){if(gameThread==null)gameThread=Thread.currentThread();if(gameThread!=Thread.currentThread())throw new ProtocolException("Game thread required");}
    private void healthy(){if(failed)throw new ProtocolException("Driver failed; discard at a verified recovery boundary");}
}
