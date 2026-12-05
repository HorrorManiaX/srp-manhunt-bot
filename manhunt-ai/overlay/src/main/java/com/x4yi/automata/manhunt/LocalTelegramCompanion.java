package com.x4yi.automata.manhunt;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Preview supervisor for an optional trusted companion on the same Minecraft host.
 * No server hooks or capabilities are changed by an unconfigured supervisor. */
final class LocalTelegramCompanion implements AutoCloseable {
    enum Mode { OFF, PROBE, SERVE }
    private final Path server;
    private volatile Process child;
    private Mode startedMode=Mode.OFF;

    LocalTelegramCompanion(Path server){ this.server=server.toAbsolutePath().normalize(); }
    private Path bundle(){return server.resolve("config/manhunt-local-telegram/bundle");}
    private Path python(){return server.resolve("config/manhunt-local-telegram/runtime/bin/python3.12");}
    private Path state(){return server.resolve("config/manhunt-local-telegram/private");}

    static Mode fromConfig(String mode){
        return switch(mode==null?"":mode.trim()){
            case "probe" -> Mode.PROBE;
            case "serve" -> Mode.SERVE;
            default -> Mode.OFF;
        };
    }
    private static Path exact(Path p, boolean directory)throws IOException{
        if(!p.toRealPath(LinkOption.NOFOLLOW_LINKS).equals(p)
            ||!p.toRealPath().equals(p)
            ||!(directory?Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS):Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)))
            throw new IOException("unexpected companion layout");
        return p;
    }
    private static final String[] ALLOWED={"LANG","LC_ALL","TZ","HOME","SSL_CERT_FILE","SSL_CERT_DIR",
        "TELEGRAM_BOT_TOKEN","ADMIN_CHAT_ID","MANHUNT_BRIDGE_THREAD_ID","MANHUNT_PREACHER_TELEGRAM_ID","SEASON_WORLD_FOLDER",
        "SEASON_START_NUMBER","MAX_PLAYERS","KILLS_OBJECTIVE","DEATHS_OBJECTIVE","MAP_URL"};
    static Map<String,String> limitedEnvironment(Map<String,String> current,Mode mode,boolean retired){
        var out=new LinkedHashMap<String,String>();
        for(String key:ALLOWED)if(current.containsKey(key)&&
            (mode==Mode.SERVE||!key.equals("TELEGRAM_BOT_TOKEN")&&!key.equals("ADMIN_CHAT_ID")))
            out.put(key,current.get(key));
        out.put("PYTHONNOUSERSITE","1");
        out.put("PYTHONDONTWRITEBYTECODE","1");
        out.put("PYTHONUNBUFFERED","1");
        out.put("MANHUNT_LEGACY_RCON","0");
        if(mode==Mode.SERVE&&retired)out.put("MANHUNT_LOCAL_CUTOVER","1");
        return out;
    }

    /** Caller must invoke off the tick thread; a running process is not proof of API readiness. */
    synchronized boolean start(Mode mode,boolean oldPollerRetired,Map<String,String> serverSecrets)throws IOException{
        if(mode==Mode.OFF||child!=null&&child.isAlive())return false;
        if(mode==Mode.SERVE&&(!oldPollerRetired||!serverSecrets.containsKey("TELEGRAM_BOT_TOKEN")
            ||!serverSecrets.containsKey("ADMIN_CHAT_ID")))return false;
        Path root=exact(server,true), base=exact(bundle(),true), interpreter=exact(python(),false);
        if(!Files.isExecutable(interpreter))throw new IOException("companion interpreter isn't executable");
        var args=new ArrayList<String>();args.add(interpreter.toString());
        if(mode==Mode.PROBE){
            args.add(exact(base.resolve("preflight.py"),false).toString());
            args.add("--config-dir");args.add(root.resolve("config").toString());
            args.add("--telegram-tls");
        }else{
            args.add(exact(base.resolve("launch_local.py"),false).toString());
            args.add("--server-root");args.add(root.toString());
            args.add("--state-dir");args.add(exact(state(),true).toString());
            args.add("--serve");args.add("--confirmed-old-poller-stopped");
        }
        var pb=new ProcessBuilder(args).directory(root.toFile());
        pb.environment().clear();pb.environment().putAll(limitedEnvironment(serverSecrets,mode,oldPollerRetired));
        pb.environment().put("PYTHONPATH",exact(base.resolve("deps"),true).toString());
        if(mode==Mode.SERVE)pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        child=pb.start();startedMode=mode;
        child.getOutputStream().close();
        return true;
    }

    /** Returns only the bounded probe's own data; live subprocess output is never surfaced. */
    synchronized byte[] finishProbe()throws IOException,InterruptedException{
        if(child==null||startedMode!=Mode.PROBE)throw new IOException("probe not running");
        if(!child.waitFor(12,TimeUnit.SECONDS)){child.destroyForcibly();throw new IOException("probe timed out");}
        try(var in=child.getInputStream()){
            byte[] data=in.readNBytes(4097);
            if(data.length>4096)throw new IOException("probe emitted unexpected output");
            return data;
        }finally{child=null;startedMode=Mode.OFF;}
    }
    boolean alive(){Process p=child;return p!=null&&p.isAlive();}

    @Override public synchronized void close(){
        if(child==null||!child.isAlive()){child=null;return;}
        child.destroy(); // SIGTERM lets the original polling application flush its state.
        try{if(!child.waitFor(Duration.ofSeconds(4).toMillis(),TimeUnit.MILLISECONDS))child.destroyForcibly();}
        catch(InterruptedException e){Thread.currentThread().interrupt();child.destroyForcibly();}
        finally{child=null;}
    }
}
