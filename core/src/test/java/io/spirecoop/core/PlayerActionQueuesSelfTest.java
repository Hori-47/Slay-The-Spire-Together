package io.spirecoop.core;

import java.util.*;
import static io.spirecoop.core.PlayerActionQueues.Kind.*;

/** Scheduling and protocol tests only; no game simulation is claimed. */
public final class PlayerActionQueuesSelfTest {
    private static int checks;
    private static final long COMBAT=42;
    private static Command command(String owner,long seq){return new Command("s",owner,seq,"PLAY_CARD",new byte[]{7});}
    private static PlayerActionQueues.Event enq(long seq,String owner,long client){return PlayerActionQueues.Event.enqueue(seq,COMBAT,command(owner,client));}
    private static PlayerActionQueues.Event tr(long seq,PlayerActionQueues.Kind kind,long action){return PlayerActionQueues.Event.transition(seq,COMBAT,kind,action);}
    private static PlayerActionQueues.Event pause(long seq,long action,long choice,String owner){return PlayerActionQueues.Event.pause(seq,COMBAT,action,choice,owner);}
    private static PlayerActionQueues.Event resume(long seq,long action,long choice,String owner){return PlayerActionQueues.Event.resume(seq,COMBAT,new PlayerChoice("s",owner,action,choice,new byte[]{9}));}
    private static PlayerActionQueues queue(){return new PlayerActionQueues("s",COMBAT,Arrays.asList("A","B"),128);}
    private static void check(boolean value,String reason){checks++;if(!value)throw new AssertionError(reason);}
    private static void rejected(PlayerActionQueues q,PlayerActionQueues.Event e){
        byte[] before=q.canonicalBytes();boolean rejected=false;
        try{q.apply(e);}catch(ProtocolException expected){rejected=true;}
        check(rejected,"Invalid event accepted");check(Arrays.equals(before,q.canonicalBytes()),"Rejected event mutated state");
    }
    public static void main(String[] args)throws Exception{
        List<PlayerActionQueues.Event> journal=Arrays.asList(
            enq(1,"A",1),enq(2,"A",2),enq(3,"B",1),tr(4,BEGIN,1),pause(5,1,1,"A"),
            tr(6,BEGIN,3),tr(7,COMPLETE,3),enq(8,"B",2),resume(9,1,1,"A"),tr(10,BEGIN,8),
            tr(11,COMPLETE,8),tr(12,BEGIN,1),pause(13,1,2,"B"),resume(14,1,2,"B"),
            tr(15,BEGIN,1),tr(16,COMPLETE,1),tr(17,BEGIN,2),tr(18,COMPLETE,2),tr(19,END_COMBAT,0));
        PlayerActionQueues host=queue();List<byte[]> hashes=new ArrayList<byte[]>();List<Long> completed=new ArrayList<Long>();
        for(PlayerActionQueues.Event e:journal){
            if(e.sequence==4)rejected(host,tr(4,BEGIN,3));
            if(e.sequence==5){check(host.nextReadyAction()==0,"No overlapping running actions");rejected(host,tr(5,END_COMBAT,0));}
            if(e.sequence==6){
                check(host.nextReadyAction()==3,"B proceeds while A waits; A second action stays blocked");
                rejected(host,resume(6,1,1,"B"));rejected(host,resume(6,1,2,"A"));rejected(host,tr(6,COMPLETE,1));
            }
            if(e.sequence==10)check(host.nextReadyAction()==8,"Resume must not jump in front of existing ready action");
            if(e.sequence==17)check(host.nextReadyAction()==2,"Owner next action unblocks after resumed action completes");
            check(host.apply(e),"New event accepted");byte[] hash=host.canonicalBytes();
            check(!host.apply(e),"Exact retry idempotent");check(Arrays.equals(hash,host.canonicalBytes()),"Retry changed state");hashes.add(hash);
            if(e.kind==COMPLETE)completed.add(e.action);
        }
        check(completed.equals(Arrays.asList(3L,8L,1L,2L)),"Completion order must differ from original intent order");
        rejected(host,enq(20,"A",3));rejected(host,resume(20,1,1,"A"));
        rejected(host,PlayerActionQueues.Event.enqueue(1,43,command("A",1)));
        rejected(host,PlayerActionQueues.Event.enqueue(1,COMBAT,new Command("s","A",1,"OTHER",new byte[0])));
        // Fresh replicas receive the same confirmed journal with different batching and roster enumeration.
        for(int batch=1;batch<=journal.size();batch++){
            PlayerActionQueues replica=new PlayerActionQueues("s",COMBAT,Arrays.asList("B","A"),128);
            for(int start=0;start<journal.size();start+=batch){
                for(int i=start;i<Math.min(start+batch,journal.size());i++){
                    replica.apply(journal.get(i));check(Arrays.equals(hashes.get(i),replica.canonicalBytes()),"Replay prefix diverged");
                }
            }
        }
        PlayerActionQueues invalid=queue();rejected(invalid,enq(2,"A",1));rejected(invalid,enq(1,"A",2));
        rejected(invalid,enq(1,"C",1));rejected(invalid,resume(1,1,1,"A"));
        rejected(invalid,PlayerActionQueues.Event.enqueue(1,COMBAT,new Command("other","A",1,"PLAY_CARD",new byte[0])));
        PlayerActionQueues bounded=new PlayerActionQueues("s",COMBAT,Arrays.asList("A","B"),1);
        bounded.apply(enq(1,"A",1));rejected(bounded,enq(2,"B",1));check(!bounded.apply(enq(1,"A",1)),"Full journal permits exact retry");
        PlayerActionQueues four=new PlayerActionQueues("s",COMBAT,Arrays.asList("D","C","B","A"),128);
        long event=0;
        for(String owner:Arrays.asList("A","B","C","D"))four.apply(enq(++event,owner,1));
        for(int i=1;i<=4;i++){four.apply(tr(++event,BEGIN,i));four.apply(pause(++event,i,1,String.valueOf((char)('A'+i-1))));}
        check(four.nextReadyAction()==0,"All four queues can wait independently");
        four.apply(resume(++event,2,1,"B"));four.apply(resume(++event,1,1,"A"));
        check(four.nextReadyAction()==2,"Reverse choice arrival follows confirmed resume order");
        four.apply(tr(++event,END_COMBAT,0));
        for(int i=1;i<=4;i++)check(four.state(i)==PlayerActionQueues.State.CANCELLED,"End cancels waiting and resumed actions");
        rejected(four,resume(++event,3,1,"C"));
        PlayerActionQueues fresh=new PlayerActionQueues("s",43,Arrays.asList("A","B"),128);
        rejected(fresh,enq(1,"A",1));check(fresh.apply(PlayerActionQueues.Event.enqueue(1,43,command("A",1))),"New battle rejects old generation but accepts fresh input");
        PlayerActionQueues a=queue(),b=queue();a.apply(enq(1,"A",1));b.apply(PlayerActionQueues.Event.enqueue(1,COMBAT,new Command("s","A",1,"PLAY_CARD",new byte[]{8})));
        check(!Arrays.equals(a.canonicalBytes(),b.canonicalBytes()),"Payload participates in scheduler snapshot");
        System.out.println("PlayerActionQueuesSelfTest: PASS ("+checks+" checks; pure scheduling, not game combat)");
    }
}
