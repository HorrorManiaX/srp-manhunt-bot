package com.x4yi.automata.manhunt;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.x4yi.automata.AutomataMod;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

/** Private, portable Ollama install; no administrator rights, shell scripts or global changes. */
final class SurvivorOllamaRuntime {
    private static final String VERSION="v0.40.4";
    private static final String DEFAULT_MODEL=selectModel();
    private static String selectModel(){
        // Conservative hardware-aware choice; keep a single model for chat and strategy.
        try{
            var os=java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if(os instanceof com.sun.management.OperatingSystemMXBean physical
                &&physical.getTotalMemorySize()>=24L*1024*1024*1024
                &&physical.getFreeMemorySize()>=12L*1024*1024*1024)return "qwen2.5:7b";
        }catch(RuntimeException|LinkageError ignored){}
        return "qwen2.5:3b";
    }
    static String defaultModel(){return DEFAULT_MODEL;}
    private static final String BASE="http://127.0.0.1:11434";
    private static final boolean AUTO=!"false".equalsIgnoreCase(System.getenv("MANHUNT_AI_OLLAMA_AUTOINSTALL"));
    private static final Path ROOT=Path.of("config","manhunt-ai-runtime").toAbsolutePath().normalize();
    private static final HttpClient LOCAL=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private static volatile String status="not started";
    private static volatile boolean running,ready;
    private static volatile long next;
    private static volatile Process owned;
    private static boolean hook;
    private record Asset(String name,String sha,long bytes){}
    private SurvivorOllamaRuntime(){}
    static String status(){return status;}
    static boolean ready(){return ready||!AUTO;}
    static synchronized void tick(){
        if(!AUTO){status="automatic setup disabled";return;}
        if("false".equalsIgnoreCase(System.getenv("MANHUNT_AI_OLLAMA_ENABLED"))
            &&"false".equalsIgnoreCase(System.getenv("MANHUNT_AI_NEURAL_ENABLED")))return;
        if(running)return;
        long now=System.nanoTime();if(next!=0&&now-next<0)return;
        running=true;
        Thread worker=new Thread(SurvivorOllamaRuntime::setup,"Manhunt-AI-Ollama-bootstrap");
        worker.setDaemon(true);worker.start();
    }
    private static void stage(String value){
        status=value;AutomataMod.LOGGER.info("ManhuntAI Ollama setup: {}",value);
    }
    private static void setup(){
        boolean success=false;
        try{
            if(!alive()){
                ready=false;
                Files.createDirectories(ROOT);
                if(owned!=null&&owned.isAlive()){
                    if(!awaitService(30))throw new IOException("managed service is not responding; see ollama.log");
                }else{
                    stage("starting installed Ollama");
                    Path exe=installed();
                    if(exe==null){
                        try{start("ollama");}catch(IOException ignored){}
                        if(owned==null||!awaitService(12)){
                            stopOwned();
                            exe=install();
                            start(exe.toString());
                        }
                    }else start(exe.toString());
                    if(!awaitService(60))throw new IOException("Ollama startup failed; see ollama.log");
                }
            }
            Set<String> wanted=new LinkedHashSet<>();
            String dialog=System.getenv().getOrDefault("MANHUNT_AI_OLLAMA_MODEL",defaultModel()).trim();
            if(!"false".equalsIgnoreCase(System.getenv("MANHUNT_AI_OLLAMA_ENABLED")))wanted.add(dialog);
            if(!"false".equalsIgnoreCase(System.getenv("MANHUNT_AI_NEURAL_ENABLED")))
                wanted.add(System.getenv().getOrDefault("MANHUNT_AI_NEURAL_MODEL",dialog).trim());
            for(String model:wanted){
                if(!model.matches("[A-Za-z0-9_.:/-]{1,100}")||model.contains("..")||model.endsWith(":cloud"))
                    throw new IOException("invalid or cloud model; automatic setup supports local models only");
                if(!hasModel(model)){
                    stage("downloading model "+model);
                    JsonObject body=new JsonObject();body.addProperty("model",model);body.addProperty("stream",false);
                    HttpResponse<String> reply=LOCAL.send(HttpRequest.newBuilder(URI.create(BASE+"/api/pull"))
                        .timeout(Duration.ofMinutes(60)).header("Content-Type","application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),HttpResponse.BodyHandlers.ofString());
                    if(reply.statusCode()!=200||!hasModel(model))throw new IOException("model pull failed: HTTP "+reply.statusCode());
                }
            }
            if(!ready)stage("ready; local models available");
            ready=true;success=true;
        }catch(Exception ex){
            ready=false;status="setup failed: "+ex.getClass().getSimpleName()+": "+String.valueOf(ex.getMessage());
            AutomataMod.LOGGER.warn("ManhuntAI Ollama {}",status);
            if(ex instanceof InterruptedException)Thread.currentThread().interrupt();
        }finally{
            next=System.nanoTime()+TimeUnit.MINUTES.toNanos(success?2:10);running=false;
        }
    }
    private static HttpResponse<String> tags()throws Exception{
        return LOCAL.send(HttpRequest.newBuilder(URI.create(BASE+"/api/tags")).timeout(Duration.ofSeconds(4)).GET().build(),HttpResponse.BodyHandlers.ofString());
    }
    private static boolean alive(){
        try{var r=tags();return r.statusCode()==200&&r.body().length()<2_000_000&&new JsonParser().parse(r.body()).getAsJsonObject().has("models");}
        catch(Exception ex){if(ex instanceof InterruptedException)Thread.currentThread().interrupt();return false;}
    }
    private static boolean hasModel(String model)throws Exception{
        var r=tags();if(r.statusCode()!=200)return false;
        String wanted=model.contains(":")?model:model+":latest";
        for(var e:new JsonParser().parse(r.body()).getAsJsonObject().getAsJsonArray("models")){
            var o=e.getAsJsonObject();if(o.has("name")&&wanted.equals(o.get("name").getAsString()))return true;
        }
        return false;
    }
    private static boolean awaitService(int seconds)throws InterruptedException{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        while(System.nanoTime()-deadline<0){
            if(alive())return true;
            if(owned!=null&&!owned.isAlive())return false;
            Thread.sleep(1000);
        }
        return false;
    }
    private static synchronized void start(String executable)throws IOException{
        ProcessBuilder pb=new ProcessBuilder(executable,"serve");
        pb.environment().put("OLLAMA_HOST","127.0.0.1:11434");
        pb.environment().put("OLLAMA_MODELS",ROOT.resolve("models").toString());
        pb.environment().put("OLLAMA_NUM_PARALLEL","1");
        pb.environment().put("OLLAMA_MAX_LOADED_MODELS","1");
        pb.environment().put("OLLAMA_KEEP_ALIVE","2m");
        pb.environment().put("OLLAMA_NO_CLOUD","1");
        pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(ROOT.resolve("ollama.log").toFile()));
        owned=pb.start();
        if(!hook){Runtime.getRuntime().addShutdownHook(new Thread(SurvivorOllamaRuntime::stopOwned,"Manhunt-AI-Ollama-stop"));hook=true;}
    }
    private static synchronized void stopOwned(){
        Process p=owned;owned=null;
        if(p!=null&&p.isAlive()){
            p.descendants().forEach(ProcessHandle::destroy);p.destroy();
            try{if(!p.waitFor(3,TimeUnit.SECONDS)){p.descendants().forEach(ProcessHandle::destroyForcibly);p.destroyForcibly();}}
            catch(InterruptedException ex){p.destroyForcibly();Thread.currentThread().interrupt();}
        }
    }
    private static boolean windows(){return System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows");}
    private static Asset asset()throws IOException{
        String os=System.getProperty("os.name","").toLowerCase(Locale.ROOT),arch=System.getProperty("os.arch","").toLowerCase(Locale.ROOT);
        boolean x64=arch.equals("amd64")||arch.equals("x86_64"),arm=arch.equals("aarch64")||arch.equals("arm64");
        if(os.contains("linux")&&x64)return new Asset("ollama-linux-amd64.tar.zst","15f31e9576d15a481e099b4145dba6e9f8c1f295927d6b8895300ae30ed3740a",1436408810L);
        if(os.contains("linux")&&arm)return new Asset("ollama-linux-arm64.tar.zst","1a314ac530d2c23bf6d2aaaf4a4aba8cc0b2a4ee8bc8fae3f3aa88bff7f7177b",1555988008L);
        if(windows()&&x64)return new Asset("ollama-windows-amd64.zip","7485a1172f8527db4342a63521b9342fc466185ff0855da378cc864ecf6354cf",1469916992L);
        if(windows()&&arm)return new Asset("ollama-windows-arm64.zip","1fe50fb62ddcfc5fe102322e4a35043ccbf4e821adfa4ef41eee21af0aa158a7",210017261L);
        throw new IOException("unsupported platform for portable installation: "+os+" "+arch);
    }
    private static Path installed(){
        Path dir=ROOT.resolve(VERSION);
        Path exe=dir.resolve(windows()?"ollama.exe":"bin/ollama");
        return Files.isRegularFile(dir.resolve(".verified"))&&Files.isRegularFile(exe)?exe:null;
    }
    private static Path install()throws Exception{
        Asset a=asset();
        long disk=DEFAULT_MODEL.endsWith(":7b")?12L:8L;
        if(Files.getFileStore(ROOT).getUsableSpace()<disk*1024*1024*1024)throw new IOException("need at least "+disk+" GiB free disk for portable Ollama and model");
        Path archive=ROOT.resolve(a.name()+".part");
        Path staging=Files.createTempDirectory(ROOT,"extract-");
        try{
            stage("downloading official Ollama "+VERSION+" ("+(a.bytes()/1048576)+" MiB)");
            HttpClient download=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();
            var response=download.send(HttpRequest.newBuilder(URI.create("https://github.com/ollama/ollama/releases/download/"+VERSION+"/"+a.name()))
                .timeout(Duration.ofMinutes(60)).GET().build(),HttpResponse.BodyHandlers.ofInputStream());
            MessageDigest digest=MessageDigest.getInstance("SHA-256");long total=0;
            try(InputStream in=response.body();OutputStream out=Files.newOutputStream(archive)){
                if(response.statusCode()!=200)throw new IOException("runtime download HTTP "+response.statusCode());
                byte[] buf=new byte[65536];int n;
                while((n=in.read(buf))!=-1){total+=n;if(total>a.bytes())throw new IOException("oversized download");digest.update(buf,0,n);out.write(buf,0,n);}
            }
            if(total!=a.bytes()||!HexFormat.of().formatHex(digest.digest()).equals(a.sha()))throw new IOException("runtime SHA-256 or size mismatch");
            stage("extracting verified runtime");
            if(windows()){
                try(ZipInputStream zip=new ZipInputStream(Files.newInputStream(archive))){
                    java.util.zip.ZipEntry entry;long expanded=0;byte[] buf=new byte[65536];
                    while((entry=zip.getNextEntry())!=null){
                        Path target=staging.resolve(entry.getName()).normalize();
                        if(!target.startsWith(staging))throw new IOException("archive path rejected");
                        if(entry.isDirectory())Files.createDirectories(target);
                        else{Files.createDirectories(target.getParent());try(OutputStream out=Files.newOutputStream(target)){
                            int n;while((n=zip.read(buf))!=-1){expanded+=n;if(expanded>12L*1024*1024*1024)throw new IOException("archive expansion limit");out.write(buf,0,n);}
                        }}
                    }
                }
            }else{
                Process tar=new ProcessBuilder("tar","--zstd","-xf",archive.toString(),"-C",staging.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(ROOT.resolve("ollama.log").toFile())).start();
                if(!tar.waitFor(15,TimeUnit.MINUTES)){tar.destroyForcibly();throw new IOException("runtime extraction timeout");}
                if(tar.exitValue()!=0)throw new IOException("tar/zstd extraction failed; see ollama.log");
            }
            Path exe=staging.resolve(windows()?"ollama.exe":"bin/ollama");
            if(!Files.isRegularFile(exe))throw new IOException("runtime executable missing");
            if(!windows()&&!Files.isExecutable(exe))throw new IOException("runtime executable permission missing");
            Files.writeString(staging.resolve(".verified"),a.sha());
            Path target=ROOT.resolve(VERSION);
            if(Files.exists(target))throw new IOException("existing incomplete runtime directory: "+target);
            Files.move(staging,target);
            return target.resolve(windows()?"ollama.exe":"bin/ollama");
        }finally{
            Files.deleteIfExists(archive);
            if(Files.exists(staging))try(var paths=Files.walk(staging)){
                for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);
            }
        }
    }
}
