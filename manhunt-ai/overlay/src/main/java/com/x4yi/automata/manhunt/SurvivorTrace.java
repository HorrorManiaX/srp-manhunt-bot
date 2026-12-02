package com.x4yi.automata.manhunt;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.google.gson.JsonObject;
/** Bounded asynchronous event trace. No credentials, full chat or environment variables. */
final class SurvivorTrace {
    private static final Path FILE=Paths.get("logs","manhunt-ai-debug.jsonl");
    private static final long LIMIT=16L*1024*1024;
    private static final ArrayBlockingQueue<String> QUEUE=new ArrayBlockingQueue<>(4096);
    private static final AtomicInteger DROPPED=new AtomicInteger();
    private static volatile boolean running;
    private static Thread worker;
    private SurvivorTrace(){}
    private static synchronized void start(){
        if(running)return;running=true;
        worker=new Thread(SurvivorTrace::writeLoop,"ManhuntAI-trace");worker.setDaemon(true);worker.start();
    }
    static void event(SurvivorPlayer bot,String type,String detail){
        start();
        JsonObject j=new JsonObject();j.addProperty("time",java.time.Instant.now().toString());
        j.addProperty("bot",bot.getName());j.addProperty("tick",bot.world.getTotalWorldTime());
        j.addProperty("dim",bot.world.provider.getDimension());j.addProperty("type",type);
        j.addProperty("x",bot.posX);j.addProperty("y",bot.posY);j.addProperty("z",bot.posZ);
        j.addProperty("detail",detail==null?"":detail.substring(0,Math.min(12000,detail.length())));
        if(!QUEUE.offer(j.toString()))DROPPED.incrementAndGet();
    }
    private static Object fileKey() throws IOException{
        return Files.readAttributes(FILE,java.nio.file.attribute.BasicFileAttributes.class).fileKey();
    }
    private static void writeLoop(){
        BufferedWriter out=null;
        String line=null;
        long size=0,nextCheck=0,nextWarning=0;
        Object key=null;
        try{
            while(running||!QUEUE.isEmpty()||line!=null){
                try{
                    long now=System.nanoTime();
                    if(out==null||now-nextCheck>=0){
                        nextCheck=now+TimeUnit.MILLISECONDS.toNanos(500);
                        boolean exists=Files.isRegularFile(FILE);
                        Object actual=exists?fileKey():null;
                        if(out==null||!exists||!java.util.Objects.equals(key,actual)){
                            if(out!=null){try{out.close();}catch(IOException ignored){}out=null;}
                            Files.createDirectories(FILE.getParent());
                            out=Files.newBufferedWriter(FILE,StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                            key=fileKey();size=Files.size(FILE);
                        }else{
                            out.flush();
                            size=Files.size(FILE); // also handle external truncation
                        }
                    }
                    if(line==null)line=QUEUE.poll(500,TimeUnit.MILLISECONDS);
                    if(line==null){out.flush();continue;}
                    if(size>=LIMIT){
                        out.close();out=null;
                        for(int i=3;i>=1;i--){
                            Path from=i==1?FILE:Paths.get(FILE+"."+(i-1));
                            Path to=Paths.get(FILE+"."+i);
                            if(Files.exists(from))Files.move(from,to,StandardCopyOption.REPLACE_EXISTING);
                        }
                        out=Files.newBufferedWriter(FILE,StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                        size=0;key=fileKey();
                    }
                    int dropped=DROPPED.getAndSet(0);
                    if(dropped>0){String warning="{\"type\":\"trace_queue_overflow\",\"dropped\":"+dropped+"}";out.write(warning);out.newLine();size+=warning.length()+1;}
                    out.write(line);out.newLine();size+=line.getBytes(StandardCharsets.UTF_8).length+1;line=null;
                    if(QUEUE.isEmpty())out.flush();
                }catch(IOException e){
                    if(out!=null){try{out.close();}catch(IOException ignored){}out=null;}
                    long now=System.nanoTime();
                    if(now-nextWarning>=0){nextWarning=now+TimeUnit.SECONDS.toNanos(30);com.x4yi.automata.AutomataMod.LOGGER.warn("ManhuntAI trace temporarily unavailable; retrying",e);}
                    if(!running)break;
                    Thread.sleep(1000);
                }
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        finally{if(out!=null)try{out.close();}catch(IOException ignored){}running=false;}
    }
    static void stop(){
        running=false;Thread t=worker;
        if(t!=null)try{t.join(2000);}catch(InterruptedException e){Thread.currentThread().interrupt();}
    }
}
