package com.x4yi.automata.manhunt;
/** Stable, explicit AI personas. Pure logic; no world or external model dependency. */
public final class SurvivorPersonality {
    public enum Style { PRACTICAL, CAUTIOUS, FRIENDLY, RESERVED, OPTIMISTIC, ANALYTICAL }
    private SurvivorPersonality(){}
    public static Style style(int hash){return Style.values()[Math.floorMod(hash,Style.values().length)];}
    public static Style forName(String name,int fallback){
        return switch(name.toLowerCase(java.util.Locale.ROOT)){
            case "alex" -> Style.PRACTICAL;
            case "boris" -> Style.FRIENDLY;
            case "mira" -> Style.CAUTIOUS;
            case "viktor" -> Style.RESERVED;
            case "lena" -> Style.OPTIMISTIC;
            case "denis" -> Style.ANALYTICAL;
            default -> style(fallback);
        };
    }
    public record Tactics(double courage,double coverPreference,int reactionTicks,int pursuitRange,int retreatRange,int strafeTicks){}
    public static Tactics tactics(Style style){
        return switch(style){
            case PRACTICAL -> new Tactics(1.20,1.0,3,100,28,9);
            case CAUTIOUS -> new Tactics(1.55,1.6,2,100,36,7);
            case FRIENDLY -> new Tactics(1.28,1.2,3,100,30,10);
            case RESERVED -> new Tactics(1.40,1.4,4,100,32,12);
            case OPTIMISTIC -> new Tactics(1.10,.9,3,100,26,8);
            case ANALYTICAL -> new Tactics(1.32,1.3,2,100,34,6);
        };
    }
    public static String description(Style style){
        return switch(style){
            case PRACTICAL -> "практичный, короткие ответы";
            case CAUTIOUS -> "осторожный, сначала оценивает опасность";
            case FRIENDLY -> "дружелюбный, охотно помогает";
            case RESERVED -> "сдержанный, говорит по делу";
            case OPTIMISTIC -> "спокойно подбадривает союзников";
            case ANALYTICAL -> "аналитический, объясняет свои действия";
        };
    }
    public static String share(Style style,int count,String material,String recipient){
        return switch(style){
            case PRACTICAL -> recipient+", передал "+count+" "+material+".";
            case CAUTIOUS -> recipient+", держи "+count+" "+material+". Остальное оставлю про запас.";
            case FRIENDLY -> recipient+", поделился ресурсами: "+count+" "+material+".";
            case RESERVED -> recipient+": "+count+" "+material+", забирай.";
            case OPTIMISTIC -> recipient+", теперь запас пополнился: "+count+" "+material+".";
            case ANALYTICAL -> recipient+", передал "+count+" "+material+" из излишков.";
        };
    }
    public static String acknowledge(Style style,String sender){
        return switch(style){
            case PRACTICAL, RESERVED -> "Принял, "+sender+".";
            case CAUTIOUS -> "Спасибо, "+sender+". Пригодится.";
            case FRIENDLY -> "Спасибо за помощь, "+sender+"!";
            case OPTIMISTIC -> "Отлично, "+sender+", продолжаем!";
            case ANALYTICAL -> "Запасы пополнены, "+sender+".";
        };
    }
}
