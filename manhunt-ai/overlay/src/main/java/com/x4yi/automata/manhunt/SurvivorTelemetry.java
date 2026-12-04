package com.x4yi.automata.manhunt;
import com.google.gson.JsonObject;
import com.x4yi.automata.AutomataMod;
/** Log genuine agent events in structured and existing Telegram-compatible chat formats.
 * The legacy SFTP parser understands <name> text; structured JSON retains the agent identity. */
final class SurvivorTelemetry {
    private SurvivorTelemetry(){}
    private static final String BOOT_ID=java.util.UUID.randomUUID().toString();
    private static final java.util.concurrent.atomic.AtomicLong EVENT_SEQUENCE=new java.util.concurrent.atomic.AtomicLong();
    static void event(String type,SurvivorPlayer player,String text){
        String body=text==null?"":text.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", " ").trim();
        body=body.substring(0,Math.min(480,body.length()));
        if(!"chat".equals(type))SurvivorTrace.event(player,"event_"+type,body);
        JsonObject data=new JsonObject();
        data.addProperty("type",type);
        data.addProperty("player",player.getName());
        data.addProperty("text",body);
        data.addProperty("ai",true);
        data.addProperty("event_id",BOOT_ID+":"+EVENT_SEQUENCE.incrementAndGet());
        data.addProperty("session_id",BOOT_ID);
        if(ManhuntLiveBridge.enabled())ManhuntLiveBridge.event(type,player.getName(),body,true);
        else if("chat".equals(type))SurvivorChatBridge.publish(player.getServer(),player.getName(),body);
        if(!ManhuntLiveBridge.enabled()&&"kill".equals(type))SurvivorChatBridge.publish(player.getServer(),player.getName(),"Уничтожил противника: "+body);
        if("death".equals(type))AutomataMod.LOGGER.debug("MANHUNT_AI_EVENT "+data.toString());
        else AutomataMod.LOGGER.info("MANHUNT_AI_EVENT "+data.toString());
        if(!player.getName().matches("[A-Za-z0-9_]{1,16}"))return;
        String line=switch(type){
            case "join", "leave" -> ""; // Lifecycle notifications are not player chat.
            case "chat" -> body;
            case "death" -> ""; // Vanilla emits the canonical death message.
            case "kill" -> "Уничтожил противника: "+body;
            default -> "";
        };
        if(!line.isEmpty())AutomataMod.LOGGER.info("<{}> {}",player.getName(),line);
    }
}
