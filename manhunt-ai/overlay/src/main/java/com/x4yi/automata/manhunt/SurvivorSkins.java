package com.x4yi.automata.manhunt;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.Agent;
import com.mojang.authlib.ProfileLookupCallback;
import com.mojang.authlib.properties.Property;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.fml.common.Loader;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** Signed skin texture properties only; never substitute the agent's name or UUID.
 * All session-server network access is isolated from the server tick. */
final class SurvivorSkins {
    private static final String[] defaults={"MHF_Steve","Searge","MHF_Alex","Grumm","jeb_","Dinnerbone"};
    private static final Map<String,Property> cache=new ConcurrentHashMap<>();
    private static final Set<String> pending=ConcurrentHashMap.newKeySet();
    private static final Map<String,Long> retryAfter=new ConcurrentHashMap<>();
    private static File disk;
    private static final ExecutorService worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"Manhunt-Skin-Resolver");t.setDaemon(true);return t;});
    private static final Map<String,String> sources=new HashMap<>();
    private static boolean initialized;
    private static void init(){
        if(initialized)return;initialized=true;
        Configuration config=new Configuration(new File(Loader.instance().getConfigDir(),"manhunt-ai-skins.cfg"));config.load();
        disk=new File(Loader.instance().getConfigDir(),"manhunt-ai-skin-cache.properties");
        if(disk.isFile())try(var in=new java.io.FileInputStream(disk)){Properties saved=new Properties();saved.load(in);for(String k:saved.stringPropertyNames())if(k.endsWith(".value")){String name=k.substring(0,k.length()-6);String sig=saved.getProperty(name+".signature");if(sig!=null&&!sig.isEmpty())cache.put(name,new Property("textures",saved.getProperty(k),sig));}}catch(java.io.IOException|RuntimeException ignored){}
        String[] names={"Alex","Boris","Mira","Viktor","Lena","Denis"};
        for(int i=0;i<names.length;i++)sources.put(names[i].toLowerCase(Locale.ROOT),config.getString(names[i],"skins",defaults[i],"Public Minecraft profile supplying signed skin texture (not its identity)."));
        if(config.hasChanged())config.save();
    }
    private static String donor(GameProfile profile){
        init();String name=profile.getName();String creator=SurvivorPopulationPolicy.creatorDonor(name);
        return sources.getOrDefault(name.toLowerCase(Locale.ROOT),creator!=null?creator:defaults[Math.floorMod(profile.getId().hashCode(),defaults.length)]);
    }
    static void prewarm(MinecraftServer server){
        init();for(String source:sources.values())request(server,source);
    }
    private static void request(MinecraftServer server,String name){
        if(!name.matches("[A-Za-z0-9_]{1,16}")||cache.containsKey(name)||System.currentTimeMillis()<retryAfter.getOrDefault(name,0L)||!pending.add(name))return;
        retryAfter.put(name,System.currentTimeMillis()+300000L);
        worker.submit(()->{
            try{
                server.getGameProfileRepository().findProfilesByNames(new String[]{name},Agent.MINECRAFT,new ProfileLookupCallback(){
                    @Override public void onProfileLookupSucceeded(GameProfile profile){
                        GameProfile full=server.getMinecraftSessionService().fillProfileProperties(profile,true);
                        for(Property p:full.getProperties().get("textures"))if(p.hasSignature()){cache.put(name,p);persist();break;}
                    }
                    @Override public void onProfileLookupFailed(GameProfile profile,Exception e){}
                });
            }catch(RuntimeException|LinkageError ignored){}
            finally{pending.remove(name);}
        });
    }
    private static void persist(){
        Properties saved=new Properties();cache.forEach((name,p)->{saved.setProperty(name+".value",p.getValue());saved.setProperty(name+".signature",p.getSignature());});
        File tmp=new File(disk.getParentFile(),disk.getName()+".tmp");
        try(var out=new java.io.FileOutputStream(tmp)){saved.store(out,"Signed Minecraft skin textures");}catch(java.io.IOException e){return;}
        try{java.nio.file.Files.move(tmp.toPath(),disk.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);}catch(java.io.IOException ignored){}
    }
    static boolean apply(MinecraftServer server,GameProfile profile){
        if(profile.getProperties().containsKey("textures"))return false;
        String source=donor(profile);Property p=cache.get(source);
        if(p==null){request(server,source);return false;}
        profile.getProperties().put("textures",p);return true;
    }
}
