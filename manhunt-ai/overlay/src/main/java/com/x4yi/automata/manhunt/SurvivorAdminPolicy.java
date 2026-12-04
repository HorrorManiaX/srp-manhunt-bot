package com.x4yi.automata.manhunt;
import java.util.Locale;
import java.util.regex.*;
/** Allowlisted orders; trusted role supplied by the bridge, never inferred from chat. */
final class SurvivorAdminPolicy {
    enum Kind { NONE, CAMPAIGN, EQUIP, FORTIFY, COLLECT, TECH, REPORT, CLEAR }
    record Order(Kind kind,String item,int count){}
    private static final Order NONE=new Order(Kind.NONE,"",0);
    static boolean authorized(int level){return level==1||level==2||level==4;}
    static boolean canReplace(int incoming,int existing){return authorized(incoming)&&incoming>=existing;}
    static Order parse(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        if(SurvivorFastChat.hiveLure(raw)||s.isEmpty()||s.matches(".*(?:не надо|не нужно|не делай|не добывай|не крафти|не строй|не выполняй|не проходи).*"))return NONE;
        if(s.matches(".*(?:отмени|сбрось|отменить) (?:задачу|поручение|миссию).*"))return new Order(Kind.CLEAR,"",0);
        if(s.matches(".*(?:отчет|доложи|отчитайся|как продвигается|какой прогресс).*"))return new Order(Kind.REPORT,"",0);
        boolean imperative=SurvivorFastChat.fortressOrder(raw)||s.matches(".*(?:хочу чтобы|нужно|надо|обязан|приказываю|поручаю|задание|задача|добудь|собери|скрафти|сделай|построй|укрепи|пройди|подготовь|вооружись|экипируйся|крафти|добывай|копай|готовься|развивайся|убей|победи|прохождение).*");
        if(!imperative)return NONE;
        if(s.matches(".*(?:финальн|пройти сборку|пройди сборку|прошел сборку|прохождение|победи паразит|пройди модпак).*"))return new Order(Kind.CAMPAIGN,"",0);
        Matcher id=Pattern.compile("(?i)([a-z0-9_]+:[a-z0-9_./-]+)").matcher(raw);
        Matcher qty=Pattern.compile("(?<![a-zа-я0-9_])([0-9]{1,3})(?![a-zа-я0-9_])").matcher(s);
        int count=qty.find()?Math.max(1,Math.min(64,Integer.parseInt(qty.group(1)))):16;
        if(id.find()){
            String item=id.group(1).toLowerCase(Locale.ROOT);
            boolean craft=s.matches(".*(?:крафт|скрафти|сделай).*");
            return new Order(craft?Kind.TECH:Kind.COLLECT,item,craft&&!qty.reset().find()?1:count);
        }
        if(SurvivorFastChat.fortressOrder(raw)||s.matches(".*(?:укреп|построй|строй|защит).*(?:баз|стен|убеж|дом).*")||s.matches(".*(?:баз|стен|убеж|дом).*(?:укреп|построй|строй|защит).*"))return new Order(Kind.FORTIFY,s.contains("обсидиан")||s.matches(".*(?:из обсы|из обси).*")?"minecraft:obsidian":"",0);
        if(s.matches(".*(?:пушк|оруж|ствол|брон|патрон|вооруж|экипир|снаряжен).*"))return new Order(Kind.EQUIP,"",0);
        String item=s.matches(".*(?:желез).*")?"minecraft:iron_ingot":s.matches(".*(?:алмаз).*")?"minecraft:diamond":s.matches(".*(?:древес|дерев|брев).*")?"minecraft:log":s.matches(".*(?:булыж|камн|камень).*")?"minecraft:cobblestone":s.matches(".*(?:уголь|угля).*")?"minecraft:coal":s.matches(".*(?:золот).*")?"minecraft:gold_ingot":s.matches(".*(?:редстоун).*")?"minecraft:redstone":s.matches(".*(?:обсидиан).*")?"minecraft:obsidian":"";
        if(!item.isEmpty())return new Order(Kind.COLLECT,item,count);
        if(s.matches(".*(?:развивайся|выживай|подготовься).*"))return new Order(Kind.CAMPAIGN,"",0);
        return NONE;
    }
}
