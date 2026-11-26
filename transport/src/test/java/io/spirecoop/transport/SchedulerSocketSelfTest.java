package io.spirecoop.transport;

import io.spirecoop.core.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import static io.spirecoop.core.PlayerActionQueues.Kind.*;

/** Four socket clients in one JVM. These are scheduling replicas, not game instances. */
public final class SchedulerSocketSelfTest {
    private static PlayerActionQueues replica(){return new PlayerActionQueues("tcp",7,Arrays.asList("A","B","C","D"),100);}
    private static PlayerActionQueues.Event enq(long seq,String owner,long client){return PlayerActionQueues.Event.enqueue(seq,7,new Command("tcp",owner,client,"PLAY_CARD",new byte[]{1,2}));}
    private static PlayerActionQueues.Event tr(long seq,PlayerActionQueues.Kind kind,long action){return PlayerActionQueues.Event.transition(seq,7,kind,action);}
    private static byte[] encode(PlayerActionQueues.Event e)throws IOException{ByteArrayOutputStream b=new ByteArrayOutputStream();SchedulerCodec.write(b,e);return b.toByteArray();}
    private static void reject(byte[] bytes)throws Exception{
        try{SchedulerCodec.read(new ByteArrayInputStream(bytes));throw new AssertionError("Malformed frame accepted");}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        final List<PlayerActionQueues.Event> events=Arrays.asList(enq(1,"A",1),enq(2,"A",2),enq(3,"B",1),
            tr(4,BEGIN,1),PlayerActionQueues.Event.pause(5,7,1,1,"A"),tr(6,BEGIN,3),tr(7,COMPLETE,3),
            enq(8,"C",1),PlayerActionQueues.Event.resume(9,7,new PlayerChoice("tcp","A",1,1,new byte[]{3})),
            tr(10,BEGIN,8),tr(11,COMPLETE,8),tr(12,BEGIN,1),tr(13,COMPLETE,1),tr(14,BEGIN,2),tr(15,COMPLETE,2),tr(16,END_COMBAT,0));
        ByteArrayOutputStream recording=new ByteArrayOutputStream();PlayerActionQueues authority=replica();List<String> expected=new ArrayList<String>();
        for(PlayerActionQueues.Event event:events){SchedulerCodec.write(recording,event);authority.apply(event);expected.add(Checksums.sha256(authority.canonicalBytes()));}
        byte[] first=encode(events.get(0));for(int i=0;i<first.length;i++)reject(Arrays.copyOf(first,i));
        byte[] bad=first.clone();bad[4]^=1;reject(bad);
        ByteArrayOutputStream extra=new ByteArrayOutputStream();new DataOutputStream(extra).writeInt(first.length-4+1);extra.write(first,4,first.length-4);extra.write(0);reject(extra.toByteArray());
        reject(new byte[]{0x7f,-1,-1,-1});
        ExecutorService workers=Executors.newFixedThreadPool(4);List<Socket> peers=new ArrayList<Socket>();
        try(ServerSocket server=new ServerSocket(0,4,InetAddress.getLoopbackAddress())){
            server.setSoTimeout(5000);List<Future<Void>> futures=new ArrayList<Future<Void>>();
            for(int n=0;n<4;n++){
                final int delay=n;
                futures.add(workers.submit(new Callable<Void>(){public Void call()throws Exception{
                    try(Socket socket=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort())){
                        socket.setSoTimeout(5000);PlayerActionQueues local=replica();DataOutputStream ack=new DataOutputStream(socket.getOutputStream());
                        for(int i=0;i<events.size();i++){
                            PlayerActionQueues.Event e=SchedulerCodec.read(socket.getInputStream());if(delay>0)Thread.sleep(delay);
                            local.apply(e);ack.writeUTF(Checksums.sha256(local.canonicalBytes()));ack.flush();
                        }
                    }return null;
                }}));
            }
            for(int n=0;n<4;n++){Socket peer=server.accept();peer.setSoTimeout(5000);peers.add(peer);}
            for(int i=0;i<events.size();i++){
                for(Socket peer:peers)SchedulerCodec.write(peer.getOutputStream(),events.get(i));
                for(Socket peer:peers)if(!expected.get(i).equals(new DataInputStream(peer.getInputStream()).readUTF()))throw new AssertionError("TCP replica divergence");
            }
            for(Future<Void> future:futures)future.get(5,TimeUnit.SECONDS);
        }finally{for(Socket peer:peers)peer.close();workers.shutdownNow();}
        for(int round=0;round<2;round++){
            PlayerActionQueues replay=replica();ByteArrayInputStream input=new ByteArrayInputStream(recording.toByteArray());
            for(String hash:expected){replay.apply(SchedulerCodec.read(input));if(!hash.equals(Checksums.sha256(replay.canonicalBytes())))throw new AssertionError("Replay diverged");}
            if(input.available()!=0)throw new AssertionError("Extra recording data");
        }
        System.out.println("SchedulerSocketSelfTest: PASS (4 TCP clients, 16 event boundaries, 2 replays, malformed frames; no game runtime)");
    }
}
