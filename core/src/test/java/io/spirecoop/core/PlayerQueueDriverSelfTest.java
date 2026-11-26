package io.spirecoop.core;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static io.spirecoop.core.PlayerActionQueues.Kind.*;

/** Uses a deliberately small adapter double, NOT vanilla cards or game objects. */
public final class PlayerQueueDriverSelfTest {
    private static int checks;
    private static void check(boolean result,String label){checks++;if(!result)throw new AssertionError(label);}
    private static void rejected(Runnable work){boolean failed=false;try{work.run();}catch(ProtocolException expected){failed=true;}check(failed,"Expected rejection");}
    private static PlayerActionQueues.Event transition(long seq,PlayerActionQueues.Kind kind,long action){return PlayerActionQueues.Event.transition(seq,9,kind,action);}
    private static PlayerActionQueues.Event enqueue(long seq,String owner){return PlayerActionQueues.Event.enqueue(seq,9,new Command("driver",owner,1,"PLAY_CARD",new byte[0]));}
    private static final class Fake implements ResumableActionAdapter {
        final int delay;int polls,calls,sum,resumeCalls;long active;boolean resumed,crash,snapshotCrash;
        final Set<Long> suspended=new TreeSet<Long>();Thread callbackThread;
        Fake(int delay){this.delay=delay;}
        void thread(){calls++;if(callbackThread==null)callbackThread=Thread.currentThread();check(callbackThread==Thread.currentThread(),"Callbacks stay on game thread");}
        public void start(long id,Command command){thread();check(active==0,"No overlap");active=id;polls=0;resumed=false;if(crash)throw new IllegalStateException("adapter failed");}
        public AsyncActionAdapter.Progress poll(){
            thread();check(active!=0,"Polling requires active context");
            if(++polls<delay)return AsyncActionAdapter.Progress.running();
            if(active==1 && !resumed)return AsyncActionAdapter.Progress.waitingForChoice("A",1);
            sum+=active==1 ? 3 : 7;return AsyncActionAdapter.Progress.complete();
        }
        public void suspend(long id){thread();check(active==id,"Suspend right context");suspended.add(id);active=0;}
        public void resume(long id,PlayerChoice choice){thread();check(active==0 && suspended.remove(id),"Restore only suspended context");check(choice.getPayload()[0]==3,"Inject recorded choice");active=id;resumed=true;polls=0;resumeCalls++;}
        public void finish(long id){thread();check(active==id,"Finish right context");active=0;}
        public void cancelAll(){thread();check(active==0,"Cancel only at boundary");suspended.clear();}
        public byte[] canonicalBytes(){thread();if(snapshotCrash)throw new IllegalStateException("snapshot failed");check(active==0,"Snapshot has no running context");return (sum+":"+suspended).getBytes(StandardCharsets.UTF_8);}
    }
    private static PlayerQueueDriver driver(Fake fake,int capacity){return new PlayerQueueDriver("driver",9,Arrays.asList("A","B"),100,capacity,fake);}
    private static void apply(PlayerQueueDriver d,PlayerActionQueues.Event event){
        d.submit(event);int ticks=0;while(d.acceptedEvent()<event.sequence){d.tick();if(++ticks>100)throw new AssertionError("Driver stuck");}
    }
    public static void main(String[] args)throws Exception{
        final List<PlayerActionQueues.Event> events=Arrays.asList(enqueue(1,"A"),enqueue(2,"B"),transition(3,BEGIN,1),
            PlayerActionQueues.Event.pause(4,9,1,1,"A"),transition(5,BEGIN,2),
            PlayerActionQueues.Event.resume(6,9,new PlayerChoice("driver","A",1,1,new byte[]{3})),
            transition(7,COMPLETE,2),transition(8,BEGIN,1),transition(9,COMPLETE,1),transition(10,END_COMBAT,0));
        List<String> hashes=null;
        for(int delay:new int[]{1,7}){
            Fake fake=new Fake(delay);final PlayerQueueDriver d=driver(fake,32);
            // Entire confirmed journal may arrive before the first animation frame.
            final AtomicReference<Throwable> workerFailure=new AtomicReference<Throwable>();
            Thread network=new Thread(new Runnable(){public void run(){try{for(PlayerActionQueues.Event e:events)d.submit(e);}catch(Throwable e){workerFailure.set(e);}}});network.start();network.join();
            check(workerFailure.get()==null && fake.calls==0,"Network submission never touches adapter");
            List<String> current=new ArrayList<String>();long last=0;int ticks=0;
            while(d.acceptedEvent()<events.size()){
                d.tick();if(++ticks>200)throw new AssertionError("Timed out");
                if(d.acceptedEvent()!=last){
                    last=d.acceptedEvent();
                    if(last==4)check(fake.suspended.contains(1L),"A context retained while B becomes available");
                    if(last==6)check(fake.resumeCalls==0 && fake.active==2,"RESUME does not interrupt executing B");
                    if(last==7)check(fake.sum==7 && fake.suspended.contains(1L),"B completed while A remained suspended");
                    if(d.activeAction()==0)current.add(Checksums.sha256(d.canonicalBytes()));
                }
            }
            check(fake.sum==10 && fake.resumeCalls==1,"Effects and choice apply exactly once");
            int calls=fake.calls;d.submit(events.get(8));d.tick();check(fake.calls==calls,"Retry does not repeat adapter completion");
            if(hashes==null)hashes=current;else check(hashes.equals(current),"Different frame delays preserve confirmed snapshots");
            Thread wrong=new Thread(new Runnable(){public void run(){try{d.tick();workerFailure.set(new AssertionError("Wrong thread accepted"));}catch(ProtocolException expected){}}});wrong.start();wrong.join();check(workerFailure.get()==null,"Wrong game thread rejected");
        }
        Fake paced=new Fake(4);PlayerQueueDriver streaming=driver(paced,2);List<String> streamingHashes=new ArrayList<String>();
        for(PlayerActionQueues.Event event:events){apply(streaming,event);if(streaming.activeAction()==0)streamingHashes.add(Checksums.sha256(streaming.canonicalBytes()));}
        check(hashes.equals(streamingHashes),"Burst and paced network delivery preserve boundary snapshots");
        final Fake fake=new Fake(1);final PlayerQueueDriver d=driver(fake,32);
        apply(d,enqueue(1,"A"));apply(d,transition(2,BEGIN,1));d.tick();
        int calls=fake.calls;for(int i=0;i<5;i++)d.tick();check(calls==fake.calls,"Unconfirmed choice boundary freezes polling");
        rejected(new Runnable(){public void run(){d.canonicalBytes();}});
        apply(d,PlayerActionQueues.Event.pause(3,9,1,1,"A"));apply(d,transition(4,END_COMBAT,0));check(fake.suspended.isEmpty(),"End clears suspended contexts");
        final Fake broken=new Fake(1);broken.crash=true;final PlayerQueueDriver fail=driver(broken,8);apply(fail,enqueue(1,"A"));fail.submit(transition(2,BEGIN,1));
        boolean threw=false;try{fail.tick();}catch(IllegalStateException expected){threw=true;}check(threw,"Adapter exception propagated");
        rejected(new Runnable(){public void run(){fail.tick();}});rejected(new Runnable(){public void run(){fail.canonicalBytes();}});
        final Fake bounded=new Fake(1);final PlayerQueueDriver small=driver(bounded,1);small.submit(enqueue(1,"A"));
        rejected(new Runnable(){public void run(){small.submit(enqueue(2,"B"));}});check(bounded.calls==0,"Inbox rejection has no game callbacks");
        final PlayerQueueDriver stale=driver(new Fake(1),8);
        rejected(new Runnable(){public void run(){stale.submit(PlayerActionQueues.Event.enqueue(1,8,new Command("driver","A",1,"PLAY_CARD",new byte[0])));}});
        final Fake mismatch=new Fake(1);final PlayerQueueDriver badChoice=driver(mismatch,8);apply(badChoice,enqueue(1,"A"));apply(badChoice,transition(2,BEGIN,1));badChoice.tick();
        badChoice.submit(PlayerActionQueues.Event.pause(3,9,1,1,"B"));rejected(new Runnable(){public void run(){badChoice.tick();}});
        check(mismatch.suspended.isEmpty(),"Mismatched choice cannot suspend wrong context");rejected(new Runnable(){public void run(){badChoice.submit(enqueue(4,"B"));}});
        final Fake snapshot=new Fake(1);final PlayerQueueDriver badSnapshot=driver(snapshot,8);snapshot.snapshotCrash=true;
        threw=false;try{badSnapshot.canonicalBytes();}catch(IllegalStateException expected){threw=true;}check(threw,"Snapshot failure propagated");
        rejected(new Runnable(){public void run(){badSnapshot.tick();}});
        System.out.println("PlayerQueueDriverSelfTest: PASS ("+checks+" checks; adapter double only, no game runtime)");
    }
}
