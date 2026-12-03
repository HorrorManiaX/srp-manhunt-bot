package com.x4yi.automata.manhunt;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Optional local model teaches by proposing a bounded skill prior, not running code.
 * A proposal must name an already implemented safe action. Actual rewards decide whether it stays useful.
 * No raw player chat, coordinates, secrets or source files are transmitted. */
final class SurvivorLearningTeacher {
    private static final String MODEL=System.getenv().getOrDefault("MANHUNT_AI_NEURAL_MODEL",
        System.getenv().getOrDefault("MANHUNT_AI_OLLAMA_MODEL",SurvivorOllamaRuntime.defaultModel())).trim();
    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"ManhuntAI-teacher");t.setDaemon(true);return t;});
    private static boolean busy;
    private static long next;
    static synchronized void review(String context,SurvivorLearning.Skill[] skills){
        if("false".equalsIgnoreCase(System.getenv("MANHUNT_AI_TEACHER_ENABLED"))||!MODEL.matches("[A-Za-z0-9_.:/-]{1,100}")||!SurvivorOllamaRuntime.ready())return;
        long now=System.nanoTime();if(busy||now<next)return;
        busy=true;next=now+TimeUnit.SECONDS.toNanos(90);
        String evidence=SurvivorLearning.shared().summary(context,skills);
        var allowed=java.util.Set.copyOf(java.util.Arrays.asList(skills));
        WORKER.execute(()->{
            boolean entered=false;
            try{
                if(!(entered=SurvivorInferenceGate.enter()))return;
                JsonObject body=new JsonObject();body.addProperty("model",MODEL);body.addProperty("stream",false);body.addProperty("format","json");
                body.addProperty("system","You teach a Minecraft game agent. Review measured trials, rewards and failures. Suggest one legal skill to experiment with. Never invent commands, coordinates or Java code. Return only JSON with a single skill field.");
                body.addProperty("prompt","Context: "+context+"; verified evidence: "+evidence+"; allowed: "+allowed);
                JsonObject options=new JsonObject();options.addProperty("num_predict",48);options.addProperty("temperature",0.15);options.addProperty("num_ctx",1024);options.addProperty("num_thread",1);body.add("options",options);
                HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
                var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:11434/api/generate")).timeout(Duration.ofSeconds(30)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
                var reply=http.send(req,HttpResponse.BodyHandlers.ofString());
                if(reply.statusCode()!=200||reply.body().length()>32768)return;
                String raw=new JsonParser().parse(reply.body()).getAsJsonObject().get("response").getAsString();
                if(raw.length()>256)return;
                JsonObject obj=new JsonParser().parse(raw).getAsJsonObject();
                if(obj.entrySet().size()!=1||!obj.has("skill")||!obj.get("skill").isJsonPrimitive()||!obj.get("skill").getAsJsonPrimitive().isString())return;
                var skill=SurvivorLearning.Skill.valueOf(obj.get("skill").getAsString());
                if(allowed.contains(skill)){
                    SurvivorLearning.shared().hint(context,skill);
                    com.x4yi.automata.AutomataMod.LOGGER.info("ManhuntAI teacher proposal: {} -> {}",context,skill);
                }
            }catch(Exception e){if(e instanceof InterruptedException)Thread.currentThread().interrupt();}
            finally{if(entered)SurvivorInferenceGate.leave();synchronized(SurvivorLearningTeacher.class){busy=false;}}
        });
    }
}
