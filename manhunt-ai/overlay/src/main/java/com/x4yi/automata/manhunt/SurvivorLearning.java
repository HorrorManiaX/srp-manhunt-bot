package com.x4yi.automata.manhunt;

import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import java.io.*;

/** Shared contextual bandit. Learns only from verified outcomes, never executes generated code.
 * The persistent store deliberately lives outside the world so new seasons retain experience.
 * All decisions remain inside the native physics, faction and permission checks. */
final class SurvivorLearning {
    enum Skill {
        MIXED, NATURAL_WOOD, CITY_SALVAGE, WIDE_SURVEY, RELOCATE,
        LOCAL_EXIT, MICRO_EXIT, LEGAL_DIG, GRAPH_EXIT,
        GUN_RECIPE, GUN_ALTERNATE, GUN_SCAVENGE,
        PATROL_NEAR, PATROL_WIDE, PATROL_TRACK,
        RETREAT_DISTANCE, RETREAT_COVER, RETREAT_EXITS
    }
    private static final Path FILE=Paths.get("config","manhunt-learning","experience.properties");
    private static final Path POLICY=Paths.get("config","manhunt-learning","skills.properties");
    private static final SurvivorLearning SHARED=new SurvivorLearning();
    static SurvivorLearning shared(){return SHARED;}
    private final Map<String,EnumMap<Skill,Stat>> tables=new TreeMap<>();
    private final Map<String,Skill> hints=new HashMap<>();
    private Map<String,Skill> fileHints=Map.of();
    private static final class Stat {int trials,failures;double mean;}
    private long revision,storedRevision,nextIO;
    private boolean loaded,writing;
    private final ExecutorService io=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"ManhuntAI-experience");t.setDaemon(true);return t;});
    private static boolean contextValid(String c){return c!=null&&c.matches("[A-Z0-9_]{1,64}");}
    private EnumMap<Skill,Stat> table(String c){
        if(!contextValid(c))throw new IllegalArgumentException("Invalid learning context");
        if(!tables.containsKey(c)&&tables.size()>=256)throw new IllegalArgumentException("Context limit");
        return tables.computeIfAbsent(c,k->new EnumMap<>(Skill.class));
    }
    private Stat stat(String c,Skill s){return table(c).computeIfAbsent(s,k->new Stat());}
    synchronized Skill choose(String c,Skill previous,boolean failed,Skill... allowed){
        if(allowed.length==0)throw new IllegalArgumentException("No legal skill");
        int total=0;for(Skill s:allowed)total+=stat(c,s).trials;
        Skill best=null;double score=Double.NEGATIVE_INFINITY;
        for(Skill s:allowed){
            if(failed&&allowed.length>1&&s==previous)continue;
            Stat a=stat(c,s);
            // Optimism for novel skills, but repeated failure penalizes the incumbent.
            double q=a.trials==0?4.0:a.mean+1.6*Math.sqrt(Math.log(total+2.0)/(a.trials+1.0));
            q-=Math.min(4,a.failures)*.65;
            if(fileHints.getOrDefault(c,hints.get(c))==s)q+=.35; // bounded prior, never an order
            if(q>score){best=s;score=q;}
        }
        return best==null?allowed[0]:best;
    }
    synchronized void observe(String c,Skill skill,double reward){
        if(skill==null||!Double.isFinite(reward))return;
        Stat a=stat(c,skill);
        reward=Math.max(-4,Math.min(4,reward));
        a.trials=Math.min(10000,a.trials+1);
        // Keep adapting when the world changes; old success cannot freeze policy.
        double alpha=Math.max(.12,1.0/a.trials);
        a.mean+=alpha*(reward-a.mean);
        a.failures=reward>0?0:Math.min(100,a.failures+1);
        revision++;
    }
    synchronized void hint(String c,Skill s){if(contextValid(c)&&s!=null&&hints.size()<256)hints.put(c,s);}
    synchronized void replaceFileHints(Properties policy){
        var replacement=new HashMap<String,Skill>();
        for(String context:new TreeSet<>(policy.stringPropertyNames())){
            if(replacement.size()>=256)break;
            if(!contextValid(context))continue;
            try{replacement.put(context,Skill.valueOf(policy.getProperty(context).trim()));}
            catch(IllegalArgumentException ignored){}
        }
        fileHints=Map.copyOf(replacement);
    }
    synchronized String summary(String c,Skill... skills){
        StringBuilder b=new StringBuilder();
        for(Skill s:skills){Stat a=stat(c,s);if(b.length()>0)b.append("; ");b.append(s).append(":n=").append(a.trials).append(",reward=").append(Math.round(a.mean*100)/100.0).append(",fail=").append(a.failures);}
        return b.toString();
    }
    synchronized Properties snapshot(){
        Properties p=new Properties();
        for(var e:tables.entrySet())for(var a:e.getValue().entrySet()){
            Stat s=a.getValue();if(s.trials>0)p.setProperty(e.getKey()+"."+a.getKey(),s.trials+","+s.mean+","+s.failures);
        }
        return p;
    }
    synchronized void restore(Properties p){
        for(String k:p.stringPropertyNames()){
            int dot=k.lastIndexOf('.');if(dot<1)continue;
            String c=k.substring(0,dot);if(!contextValid(c)||!tables.containsKey(c)&&tables.size()>=256)continue;
            try{
                Skill skill=Skill.valueOf(k.substring(dot+1));String[] a=p.getProperty(k).split(",");
                if(a.length!=3)continue;
                int n=Integer.parseInt(a[0]),f=Integer.parseInt(a[2]);double m=Double.parseDouble(a[1]);
                if(n<1||n>10000||f<0||f>100||!Double.isFinite(m)||Math.abs(m)>4)continue;
                Stat s=stat(c,skill);if(s.trials>0)continue;
                s.trials=n;s.failures=f;s.mean=m;
            }catch(IllegalArgumentException ignored){}
        }
    }
    synchronized String report(){
        int trials=0,positive=0;for(var t:tables.values())for(Stat s:t.values()){trials+=s.trials;if(s.mean>0)positive++;}
        return "contexts="+tables.size()+" trials="+trials+" positiveSkills="+positive+" persistent="+loaded+" saved="+(revision==storedRevision);
    }
    private static Properties read(Path p)throws IOException{
        Properties v=new Properties();
        if(Files.isRegularFile(p)&&Files.size(p)<=262144)try(InputStream in=Files.newInputStream(p)){v.load(in);}
        return v;
    }
    void flushOnShutdown(){
        try{io.submit(()->{try{if(!loaded)restore(read(FILE));write(snapshot());}catch(IOException ignored){}}).get(2,TimeUnit.SECONDS);}
        catch(InterruptedException ex){Thread.currentThread().interrupt();}catch(ExecutionException|TimeoutException ignored){}
    }
    private static void write(Properties saved)throws IOException{
        Files.createDirectories(FILE.getParent());Path tmp=FILE.resolveSibling("experience.tmp");
        try(OutputStream out=Files.newOutputStream(tmp)){saved.store(out,"ManhuntAI verified skill outcomes");}
        try{Files.move(tmp,FILE,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
        catch(AtomicMoveNotSupportedException e){Files.move(tmp,FILE,StandardCopyOption.REPLACE_EXISTING);}
    }
    /** Called on the server thread; actual disk I/O runs on a bounded daemon. */
    synchronized void tick(){
        long now=System.nanoTime();
        if(writing||now<nextIO)return;
        nextIO=now+TimeUnit.SECONDS.toNanos(20);writing=true;
        boolean initial=!loaded;
        Properties saved=snapshot();long version=revision;
        io.execute(()->{
            try{
                if(initial){restore(read(FILE));synchronized(this){loaded=true;} }
                Properties policy=read(POLICY);
                replaceFileHints(policy);
                if(!initial&&version!=storedRevision){
                    write(saved);
                    synchronized(this){storedRevision=version;}
                }
            }catch(IOException|RuntimeException ex){/* Keep running from memory; retry next interval. */}
            finally{synchronized(this){writing=false;}}
        });
    }
}
