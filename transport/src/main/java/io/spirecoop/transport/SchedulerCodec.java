package io.spirecoop.transport;

import io.spirecoop.core.PlayerActionQueues;
import java.io.*;

/** Separate versioned scheduling journal protocol; not silently mixed with the old combat relay. */
public final class SchedulerCodec {
    private static final int MAGIC=0x53514d31, MAX=128*1024;
    private SchedulerCodec(){}
    public static void write(OutputStream stream,PlayerActionQueues.Event event)throws IOException{
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();DataOutputStream body=new DataOutputStream(buffer);
        body.writeInt(MAGIC);body.writeUTF(event.kind.name());body.writeLong(event.sequence);body.writeLong(event.combat);
        switch(event.kind){
            case ENQUEUE: BinaryCodec.write(body,WireMessage.command(event.command));break;
            case RESUME: BinaryCodec.write(body,WireMessage.choice(WireMessage.CONFIRMED_CHOICE,event.selection));break;
            case PAUSE: body.writeLong(event.action);body.writeLong(event.choice);body.writeUTF(event.choiceOwner);break;
            default: body.writeLong(event.action);break;
        }
        body.flush();byte[] bytes=buffer.toByteArray();if(bytes.length>MAX)throw new IOException("Scheduler frame too large");
        synchronized(stream){DataOutputStream out=new DataOutputStream(stream);out.writeInt(bytes.length);out.write(bytes);out.flush();}
    }
    public static PlayerActionQueues.Event read(InputStream stream)throws IOException{
        DataInputStream in=new DataInputStream(stream);int length=in.readInt();
        if(length<30 || length>MAX)throw new IOException("Invalid scheduler frame length");
        byte[] bytes=new byte[length];in.readFully(bytes);DataInputStream body=new DataInputStream(new ByteArrayInputStream(bytes));
        if(body.readInt()!=MAGIC)throw new IOException("Wrong scheduler protocol");
        try{
            PlayerActionQueues.Kind kind=PlayerActionQueues.Kind.valueOf(body.readUTF());long seq=body.readLong(),combat=body.readLong();
            PlayerActionQueues.Event event;
            switch(kind){
                case ENQUEUE:
                    WireMessage command=BinaryCodec.read(body);if(command.getKind()!=WireMessage.COMMAND)throw new IOException("Expected command");
                    event=PlayerActionQueues.Event.enqueue(seq,combat,command.getCommand());break;
                case RESUME:
                    WireMessage choice=BinaryCodec.read(body);if(choice.getKind()!=WireMessage.CONFIRMED_CHOICE)throw new IOException("Expected confirmed choice");
                    event=PlayerActionQueues.Event.resume(seq,combat,choice.getChoice());break;
                case PAUSE: event=PlayerActionQueues.Event.pause(seq,combat,body.readLong(),body.readLong(),body.readUTF());break;
                default: event=PlayerActionQueues.Event.transition(seq,combat,kind,body.readLong());break;
            }
            if(body.available()!=0)throw new IOException("Trailing scheduler data");return event;
        }catch(IllegalArgumentException invalid){throw new IOException("Invalid scheduler event",invalid);}
    }
}
