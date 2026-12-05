package com.x4yi.automata.manhunt;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.LinkedHashMap;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Opt-in same-host Telegram supervisor. No token/default polling and no network listener. */
final class ManhuntTelegramHostControl {
    private static final Path ROOT=Path.of(".").toAbsolutePath().normalize();
    private static final LocalTelegramCompanion worker=new LocalTelegramCompanion(ROOT);
    private static final ExecutorService queue=Executors.newSingleThreadExecutor(job->{
        var thread=new Thread(job,"Manhunt-local-telegram");thread.setDaemon(true);return thread;
    });
    private static volatile String status="off";
    private static volatile boolean bootChecked, stopping;
    private static final Set<String> KEYS=Set.of("TELEGRAM_BOT_TOKEN","ADMIN_CHAT_ID","MANHUNT_BRIDGE_THREAD_ID","MANHUNT_PREACHER_TELEGRAM_ID",
        "SEASON_WORLD_FOLDER","SEASON_START_NUMBER","MAX_PLAYERS","KILLS_OBJECTIVE","DEATHS_OBJECTIVE","MAP_URL");
    private ManhuntTelegramHostControl(){}
    static String status(){return worker.alive()?status:status.equals("process running")?"process no longer running":status;}
    static void boot(){
        if(bootChecked)return;
        bootChecked=true;
        var marker=ROOT.resolve("config/manhunt-local-telegram/auto-start");
        if(Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS))submit("start");
    }
    static boolean submit(String operation){
        if(stopping||!(operation.equals("start")||operation.equals("probe")))return false;
        synchronized(ManhuntTelegramHostControl.class){
            if(status.equals("queued")||status.equals("starting")||worker.alive())return false;
            status="queued";
        }
        queue.execute(()->{
            status="starting";
            try {
                if(stopping){status="off";return;}
                if(operation.equals("probe")){
                    if(!worker.start(LocalTelegramCompanion.Mode.PROBE,false,System.getenv())){status="probe not started";return;}
                    String raw=new String(worker.finishProbe(),StandardCharsets.UTF_8);
                    // Do not surface arbitrary subprocess output, paths, or connection details.
                    boolean deps=raw.contains("\"apscheduler\": true")&&raw.contains("\"httpx\": true")&&raw.contains("\"telegram\": true")&&raw.contains("\"sqlite3\": true");
                    status=(raw.contains("\"tls\": true")?"HTTPS ready":"HTTPS unverified")+", "+(deps?"dependencies ready":"dependencies unverified")
                        +", "+(raw.contains("\"mailbox_exists\": true")?"mailbox ready":"mailbox unverified");
                    return;
                }
                var cfg=ROOT.resolve("config/manhunt-local-telegram/private/telegram.properties");
                if(!safePrivateFile(cfg)){status="private cutover configuration missing or not permissioned";return;}
                var p=new Properties();
                try(var in=Files.newBufferedReader(cfg,StandardCharsets.UTF_8)){p.load(in);}
                if(!"yes".equals(p.getProperty("OLD_POLLER_STOPPED"))||!"yes".equals(p.getProperty("TOKEN_REPLACED_AFTER_PUBLIC_EXPORT"))){
                    status="cutover not confirmed";return;
                }
                var env=new LinkedHashMap<String,String>(System.getenv());
                for(String key:KEYS)if(p.getProperty(key)!=null)env.put(key,p.getProperty(key));
                String token=env.getOrDefault("TELEGRAM_BOT_TOKEN","");
                if(!token.matches("[1-9][0-9]{3,15}:[A-Za-z0-9_-]{20,100}")||!env.getOrDefault("ADMIN_CHAT_ID","").matches("[1-9][0-9]{4,18}")){
                    status="private settings incomplete";return;
                }
                String expected=p.getProperty("EXPECTED_BOT_ID","");
                String revoked=p.getProperty("REVOKED_TOKEN_SHA256","");
                String fingerprint=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
                if(!expected.matches("[1-9][0-9]{3,15}")||!token.startsWith(expected+":")
                    ||!revoked.matches("[a-f0-9]{64}")||java.security.MessageDigest.isEqual(revoked.getBytes(StandardCharsets.US_ASCII),
                    fingerprint.getBytes(StandardCharsets.US_ASCII))){
                    status="new credential does not match expected bot or repeats the exposed credential";return;
                }
                status=worker.start(LocalTelegramCompanion.Mode.SERVE,true,env)?"process running":"process not started";
            }catch(Exception e){status="local Telegram "+operation+" failed ("+e.getClass().getSimpleName()+")";}
        });
        return true;
    }
    static boolean safePrivateFile(Path p)throws java.io.IOException{
        if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||!p.toRealPath().equals(p)||Files.size(p)>16_384)return false;
        var perms=Files.getPosixFilePermissions(p,LinkOption.NOFOLLOW_LINKS);
        var parent=Files.getPosixFilePermissions(p.getParent(),LinkOption.NOFOLLOW_LINKS);
        // The launcher independently validates the state directory's numeric ownership and no symlinks.
        return Set.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE).containsAll(perms)
            &&Set.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE).containsAll(parent)
            &&perms.contains(PosixFilePermission.OWNER_READ)&&parent.contains(PosixFilePermission.OWNER_EXECUTE);
    }
    static void stop(){
        stopping=true;
        if(!worker.alive())return;
        // Only at server shutdown: leave time for the local mailbox consumer to send the already-queued stop event.
        try{Thread.sleep(3200);}catch(InterruptedException e){Thread.currentThread().interrupt();}
        worker.close();status="off";
    }
}
