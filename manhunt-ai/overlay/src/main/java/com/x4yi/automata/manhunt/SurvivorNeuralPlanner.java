package com.x4yi.automata.manhunt;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.*;
import static com.x4yi.automata.manhunt.SurvivorNeuralPolicy.Goal;

/** Shared bounded loopback worker. Only immutable snapshots leave the server thread. */
final class SurvivorNeuralPlanner {
    private static final String MODEL=System.getenv().getOrDefault("MANHUNT_AI_NEURAL_MODEL",
        System.getenv().getOrDefault("MANHUNT_AI_OLLAMA_MODEL",SurvivorOllamaRuntime.defaultModel())).trim();
    private static final boolean ENABLED=!"false".equalsIgnoreCase(System.getenv("MANHUNT_AI_NEURAL_ENABLED"))
        &&MODEL.matches("[A-Za-z0-9_.:/-]{1,100}");
    private static final ThreadPoolExecutor EXECUTOR=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(2),r->{Thread t=new Thread(r,"Manhunt-AI-strategy");t.setDaemon(true);return t;},
        new ThreadPoolExecutor.AbortPolicy());
    private static volatile long retryAfter;
    private static volatile int failures;
    private static volatile String connection="not contacted";
    static String connectionStatus(){return "model="+MODEL+" | "+(!ENABLED?"disabled or invalid model":connection);}
    private static HttpClient http; // used by the single worker only
    private Future<Goal> pending;
    private long nextRequest,submitted;
    private int requestedPhase=-999;
    private String status="default";
    String status(){return status;}
    private long lastRecovery;
    void requestRecovery(){long now=System.nanoTime();if(lastRecovery==0||now-lastRecovery>=TimeUnit.SECONDS.toNanos(30)){lastRecovery=now;nextRequest=0;}}
    Goal decide(String observation,Set<Goal> allowed,int phase){
        if(!ENABLED||!SurvivorOllamaRuntime.ready())return Goal.DEFAULT;
        long now=System.nanoTime();
        if(pending!=null&&pending.isDone()){
            Future<Goal> completed=pending;pending=null;
            try{
                Goal result=completed.get();
                if(now-submitted<TimeUnit.SECONDS.toNanos(75)&&phase==requestedPhase&&allowed.contains(result)){
                    status=result.name();return result;
                }
            }catch(InterruptedException ex){Thread.currentThread().interrupt();}
            catch(ExecutionException|CancellationException ex){status="fallback";}
        }
        if(pending!=null||allowed.isEmpty()||(nextRequest!=0&&now-nextRequest<0)
            ||(retryAfter!=0&&now-retryAfter<0))return Goal.DEFAULT;
        // Jitter reduces request bursts when multiple bots first become eligible.
        nextRequest=now+TimeUnit.SECONDS.toNanos(35+ThreadLocalRandom.current().nextInt(21));
        submitted=now;requestedPhase=phase;
        String snapshot=observation.substring(0,Math.min(3000,observation.length()));
        Set<Goal> legal=Set.copyOf(allowed);
        try{
            pending=EXECUTOR.submit(()->request(snapshot,legal,now));status="thinking";
        }catch(RejectedExecutionException ex){status="queue busy";}
        return Goal.DEFAULT;
    }
    private static Goal request(String state,Set<Goal> allowed,long submitted){
        if(System.nanoTime()-submitted>TimeUnit.SECONDS.toNanos(8)
            ||(retryAfter!=0&&System.nanoTime()-retryAfter<0))return Goal.DEFAULT;
        if(!SurvivorInferenceGate.enter())return Goal.DEFAULT;
        try{
            JsonObject data=new JsonObject();data.addProperty("model",MODEL);data.addProperty("stream",false);
            data.addProperty("format","json");data.addProperty("keep_alive","10m");
            data.addProperty("system","You are the strategic survival planner for a Minecraft SRP Manhunt human faction bot. "
                +"Choose exactly one goal from the allowed enum. Consider SRP phase, role, real inventory, prior progress and recent plan outcome. "
                +"Coordinate complementary jobs with nearby allies. At SRP phase 4 and later favor ranged supplies, defense and survivable technology over redundant mining. Use objective success/failure history to avoid repeating failed strategies. Do not invent resources or commands. DEFAULT preserves ordinary progression. "
                +"If route failures recur or the bot is stationary and RELOCATE is allowed, prefer a different reachable search area instead of the same blocked resource. Navigation is executed by a validated local planner, never invent coordinates. "
                +"Plan for several minutes: prioritize the role specialization, choose a complementary objective not claimed by a nearby ally, and avoid areas with high visit/failure cost. A successful task is more important than repeatedly requesting a new goal. If late SRP phase, prepare defenses and ammunition before optional travel. "
                +"Return only a JSON object with a single goal string, e.g. {\"goal\":\"DEFAULT\"}.");
            data.addProperty("prompt","Allowed goals: "+allowed+"\nServer observation: "+state);
            JsonObject opts=new JsonObject();opts.addProperty("num_predict",24);opts.addProperty("temperature",0.2);opts.addProperty("num_ctx",2048);opts.addProperty("num_thread",Math.max(1,Math.min(4,Integer.getInteger("manhunt.ai.ollama.threads",1))));data.add("options",opts);
            if(http==null)http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
            HttpRequest req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:11434/api/generate"))
                .timeout(Duration.ofSeconds(25)).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(data.toString())).build();
            HttpResponse<String> reply=http.send(req,HttpResponse.BodyHandlers.ofString());
            if(reply.statusCode()!=200)throw new java.io.IOException("Ollama HTTP "+reply.statusCode()+(reply.statusCode()==404?" (model missing; run ollama pull "+MODEL+")":""));
            if(reply.body().length()>32768)throw new java.io.IOException("response too large");
            JsonObject envelope=new JsonParser().parse(reply.body()).getAsJsonObject();
            String generated=envelope.get("response").getAsString();
            if(generated.length()>512)throw new java.io.IOException("invalid plan");
            JsonObject plan=new JsonParser().parse(generated).getAsJsonObject();
            if(plan.entrySet().size()!=1||!plan.has("goal")||!plan.get("goal").isJsonPrimitive()
                ||!plan.get("goal").getAsJsonPrimitive().isString())throw new java.io.IOException("invalid goal");
            Goal result=SurvivorNeuralPolicy.validate(plan.get("goal").getAsString(),allowed);
            failures=0;retryAfter=0;connection="connected";return result;
        }catch(Exception ex){
            if(ex instanceof InterruptedException)Thread.currentThread().interrupt();
            connection=ex instanceof java.net.ConnectException?"connection refused (start Ollama on Minecraft server host)"
                :ex instanceof java.net.http.HttpTimeoutException?"request timed out (model cold or overloaded)"
                :ex instanceof java.io.IOException?ex.getMessage():ex.getClass().getSimpleName();
            if(failures==0)com.x4yi.automata.AutomataMod.LOGGER.warn("ManhuntAI Ollama strategy: {} (model {})",connection,MODEL);
            failures=Math.min(5,failures+1);
            retryAfter=System.nanoTime()+TimeUnit.SECONDS.toNanos(Math.min(120,5L<<failures));
            return Goal.DEFAULT;
        }finally{SurvivorInferenceGate.leave();}
    }
}
