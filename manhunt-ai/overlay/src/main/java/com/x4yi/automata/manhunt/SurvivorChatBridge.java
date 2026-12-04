package com.x4yi.automata.manhunt;
import java.util.*;
import java.nio.charset.StandardCharsets;
import com.google.gson.JsonObject;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.storage.WorldSavedData;
/** Durable world-save outbox and bounded, retry-safe incoming fragments. All calls on server thread. */
public final class SurvivorChatBridge extends WorldSavedData {
    private static final String KEY="manhunt_chat_bridge_v2";
    private final LinkedHashMap<String,String[]> outgoing=new LinkedHashMap<>();
    private final LinkedHashSet<String> seen=new LinkedHashSet<>();
    private final LinkedHashMap<String,Parts> partial=new LinkedHashMap<>();
    private boolean enabled=true;
    private static final class Parts {
        final String name;final int role;final String[] chunks;final long created=System.currentTimeMillis();
        Parts(String n,int r,int count){name=n;role=r;chunks=new String[count];}
    }
    record Incoming(String id,String name,int role,String text){}
    public SurvivorChatBridge(){super(KEY);}
    public SurvivorChatBridge(String name){super(name);}
    static SurvivorChatBridge get(MinecraftServer server){
        var world=server.getWorld(0);var storage=world.getPerWorldStorage();
        var data=(SurvivorChatBridge)storage.getOrLoadData(SurvivorChatBridge.class,KEY);
        if(data==null){data=new SurvivorChatBridge();storage.setData(KEY,data);}return data;
    }
    static String clean(String s){
        if(s==null)return "";
        String t=s.replaceAll("[\\p{Cntrl}\\p{Cf}§]"," ").trim();
        if(t.length()>8192)t=t.substring(0,8192);
        return t;
    }
    static String encode(String s){return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));}
    static void publish(MinecraftServer server,String player,String text){
        if(server==null||server.getWorld(0)==null)return;
        var b=get(server);
        if(!b.enabled)return;
        String t=clean(text);if(t.isEmpty())return;
        b.outgoing.put(UUID.randomUUID().toString(),new String[]{player,t});b.markDirty();
    }
    String next(){
        if(!enabled){enabled=true;markDirty();}
        if(outgoing.isEmpty())return "TGOUT_EMPTY";
        var e=outgoing.entrySet().iterator().next();
        // Vanilla player/AI lines fit comfortably in a single RCON response.
        JsonObject j=new JsonObject();j.addProperty("id",e.getKey());j.addProperty("player",e.getValue()[0]);j.addProperty("text",e.getValue()[1]);
        return "TGOUT "+encode(j.toString());
    }
    void ack(String id){if(outgoing.remove(id)!=null)markDirty();}
    boolean seen(String id){return seen.contains(id);}
    void accepted(String id){
        seen.add(id);while(seen.size()>8192)seen.remove(seen.iterator().next());partial.remove(id);markDirty();
    }
    Incoming part(String[] args)throws IllegalArgumentException{
        if(args.length!=8||!args[1].matches("[1-9][0-9]{0,18}")||!args[2].matches("[A-Za-z0-9_]{1,16}")||!args[3].matches("[0124]")||!args[4].matches("[1-9][0-9]{0,18}")||!args[5].matches("[0-9]{1,2}")||!args[6].matches("[0-9]{1,2}")||!args[7].matches("[A-Za-z0-9_-]{1,768}"))throw new IllegalArgumentException("Invalid TG fragment");
        String id=args[1]+":"+args[4];
        if(seen(id))return new Incoming(id,args[2],0,null);
        int i=Integer.parseInt(args[5]),total=Integer.parseInt(args[6]),role=Integer.parseInt(args[3]);
        if(total<1||total>64||i>=total)throw new IllegalArgumentException("Invalid TG fragment index");
        long now=System.currentTimeMillis();partial.values().removeIf(x->now-x.created>300000);
        Parts p=partial.get(id);
        if(p==null){if(partial.size()>=256)throw new IllegalArgumentException("TG assembler busy");p=new Parts(args[2],role,total);partial.put(id,p);}
        if(!p.name.equals(args[2])||p.role!=role||p.chunks.length!=total){partial.remove(id);throw new IllegalArgumentException("TG fragment metadata changed");}
        p.chunks[i]=args[7];
        StringBuilder all=new StringBuilder();for(String c:p.chunks){if(c==null)return null;all.append(c);}
        try{
            byte[] data=Base64.getUrlDecoder().decode(all.toString());
            String msg=clean(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString());
            if(msg.isEmpty())throw new IllegalArgumentException("Empty TG text");
            return new Incoming(id,p.name,p.role,msg);
        }catch(Exception e){partial.remove(id);throw new IllegalArgumentException("Invalid TG text");}
    }
    @Override public void readFromNBT(NBTTagCompound n){
        enabled=n.getBoolean("enabled");outgoing.clear();seen.clear();
        NBTTagList q=n.getTagList("outgoing",10);for(int i=0;i<q.tagCount();i++){var e=q.getCompoundTagAt(i);outgoing.put(e.getString("id"),new String[]{e.getString("player"),e.getString("text")});}
        NBTTagList ids=n.getTagList("seen",8);for(int i=0;i<ids.tagCount();i++)seen.add(ids.getStringTagAt(i));
    }
    @Override public NBTTagCompound writeToNBT(NBTTagCompound n){
        n.setBoolean("enabled",enabled);NBTTagList q=new NBTTagList(),ids=new NBTTagList();
        for(var e:outgoing.entrySet()){var v=new NBTTagCompound();v.setString("id",e.getKey());v.setString("player",e.getValue()[0]);v.setString("text",e.getValue()[1]);q.appendTag(v);}
        for(String id:seen)ids.appendTag(new NBTTagString(id));
        n.setTag("outgoing",q);n.setTag("seen",ids);return n;
    }
}
