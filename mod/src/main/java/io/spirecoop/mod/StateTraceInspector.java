package io.spirecoop.mod;

import com.google.gson.GsonBuilder;
import io.spirecoop.core.Checksums;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Reads closed state formats without creating game objects or starting graphics. */
public final class StateTraceInspector {
    private final DataInputStream input;
    private final Map<String,Object> fields = new LinkedHashMap<String,Object>();
    private StateTraceInspector(byte[] data) {
        if (data == null || data.length > 10*1024*1024) { throw new IllegalArgumentException("Invalid trace size"); }
        input=new DataInputStream(new ByteArrayInputStream(data));
    }
    public static Map<String,Object> inspect(byte[] data) throws IOException {
        StateTraceInspector reader=new StateTraceInspector(data); reader.read(); return reader.fields;
    }
    private void add(String name, Object value) throws IOException {
        if (fields.put(name,value)!=null) { throw new IOException("Duplicate trace field: "+name); }
    }
    private void text(String name) throws IOException { add(name,input.readUTF()); }
    private void number(String name) throws IOException { add(name,input.readInt()); }
    private void flag(String name) throws IOException { add(name,input.readBoolean()); }
    private int count(String name, int max) throws IOException {
        int result=input.readInt(); if(result<0 || result>max) { throw new IOException("Invalid count: "+name); }
        add(name,result); return result;
    }
    private void numbers(String prefix, String... names) throws IOException { for(String name:names){number(prefix+name);} }
    private void flags(String prefix, String... names) throws IOException { for(String name:names){flag(prefix+name);} }
    private void read() throws IOException {
        String format=input.readUTF();
        boolean v10="controlled-vanilla-card-chain/v10".equals(format);
        if(!v10 && !"controlled-vanilla-card-chain/v9".equals(format)) { throw new IOException("Unsupported trace format: "+format); }
        add("format",format); text("fixture"); add("action",input.readLong()); number("round"); text("phase");
        text("lastEnemyTarget"); number("lastEnemyBlockLoss"); flags("","victory","defeat");
        numbers("","revivedPlayers","enemyTurnIndex","playerPhaseIndex"); text("lastOutcome"); number("poisonKills");
        if(v10){flag("battleStarted");number("monsterPreparations");}
        int players=count("playerCount",4); if(players<2){throw new IOException("Invalid player count");}
        for(int i=0;i<players;i++){
            String p="players/"+input.readUTF()+"/";
            text(p+"class"); flag(p+"ended"); numbers(p,"generated","health");
            flags(p,"dead","dying","bloodied"); numbers(p,"lastDamageTaken","damagedThisCombat","maxHealth","block","energy","cardsPlayedThisTurn");
            if(v10){
                numbers(p,"gameHandSize","energyMaster");
                int relics=count(p+"relics/count",1000);
                for(int r=0;r<relics;r++){
                    String rp=p+"relics/"+r+"/"; text(rp+"id");number(rp+"counter");flags(rp,"usedUp","grayscale");
                }
                pile(p+"masterDeck/");
            }
            powers(p);
            for(String pile:new String[]{"hand","draw","discard","exhaust","limbo"}) { pile(p+pile+"/"); }
            int drawn=count(p+"drawHistory/count",10000); for(int c=0;c<drawn;c++){text(p+"drawHistory/"+c);}
            number(p+"discardedNumber");
            int stats=count(p+"statistics/count",1000); for(int c=0;c<stats;c++){number(p+"statistics/"+input.readUTF());}
            int played=count(p+"played/count",10000); for(int c=0;c<played;c++){text(p+"played/"+c);}
        }
        int enemies=count("enemyCount",100);
        for(int i=0;i<enemies;i++){
            String p="enemies/"+input.readUTF()+"/"; text(p+"type"); numbers(p,"health","maxHealth","block"); flags(p,"dying","dead");
            add(p+"nextMove",input.readByte()); text(p+"intent");
            int moves=count(p+"moves/count",10000); for(int m=0;m<moves;m++){add(p+"moves/"+m,input.readByte());}
            int attacks=count(p+"damage/count",1000); for(int a=0;a<attacks;a++){numbers(p+"damage/"+a+"/","base","output");}
            powers(p);
        }
        int rngs=count("rngCount",100);
        for(int i=0;i<rngs;i++){
            String p="rng/"+input.readUTF()+"/"; number(p+"counter"); add(p+"state0",input.readLong()); add(p+"state1",input.readLong());
        }
        if(input.available()!=0){throw new IOException("Trailing trace bytes");}
    }
    private void pile(String prefix) throws IOException {
        int count=count(prefix+"count",10000);
        for(int i=0;i<count;i++){
            String p=prefix+i+"/"; text(p+"id"); text(p+"type");
            numbers(p,"upgrades","cost","costForTurn","baseDamage","baseBlock","baseMagic","magic");
            flags(p,"exhaust","freeToPlayOnce","ethereal","retain","selfRetain");
        }
    }
    private void powers(String prefix) throws IOException {
        int count=count(prefix+"powers/count",1000);
        for(int i=0;i<count;i++){
            String id=input.readUTF(), p=prefix+"powers/"+id+"/"; number(p+"amount"); text(p+"owner");
            if("Vulnerable".equals(id) || "Weakened".equals(id)){flag(p+"justApplied");}
            else if("Poison".equals(id)){text(p+"source");}
            else if(!"Strength".equals(id) && !"Dexterity".equals(id)){throw new IOException("Unsupported power: "+id);}
        }
    }
    private static byte[] readFile(String file) throws IOException {
        Path path=Paths.get(file); if(Files.size(path)>10*1024*1024){throw new IOException("Trace file too large");} return Files.readAllBytes(path);
    }
    public static void main(String[] args) throws Exception {
        if(args.length<1 || args.length>2){throw new IllegalArgumentException("state.bin [other-state.bin]");}
        byte[] left=readFile(args[0]); Map<String,Object> a=inspect(left);
        if(args.length==1){System.out.println(new GsonBuilder().setPrettyPrinting().create().toJson(a));return;}
        byte[] right=readFile(args[1]); Map<String,Object> b=inspect(right);
        Set<String> keys=new LinkedHashSet<String>(a.keySet()); keys.addAll(b.keySet());
        List<Map<String,Object>> differences=new ArrayList<Map<String,Object>>();
        for(String key:keys){if(!Objects.equals(a.get(key),b.get(key))){
            Map<String,Object> difference=new LinkedHashMap<String,Object>(); difference.put("field",key);
            difference.put("left",a.get(key)); difference.put("right",b.get(key)); differences.add(difference);
        }}
        Map<String,Object> result=new LinkedHashMap<String,Object>(); result.put("same",Arrays.equals(left,right));
        result.put("leftSha256",Checksums.sha256(left)); result.put("rightSha256",Checksums.sha256(right));
        result.put("differenceCount",differences.size()); result.put("differences",differences.subList(0,Math.min(100,differences.size())));
        System.out.println(new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(result));
    }
}
