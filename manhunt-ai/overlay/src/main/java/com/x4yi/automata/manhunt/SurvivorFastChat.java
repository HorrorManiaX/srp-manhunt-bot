package com.x4yi.automata.manhunt;
/** Common questions use actual game state, not language-model guesses. */
final class SurvivorFastChat {
    enum Query { NONE, ACTIVITY, HEALTH, PHASE, GREETING, THANKS, ACK }
    static Query classify(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        if(s.matches(".*(?:фаз[аеуы]|этап эволюции|уровень эволюции|поколение паразитов).*")
            &&s.matches(".*(?:как|какая|какой|сколько|че|чо|что|какую|живется|живешь).*"))return Query.PHASE;
        if(s.matches(".*(?:чем (?:ты )?занимаешься|чем занят|(?:что|че|чо) (?:ты )?(?:сейчас |щас )?делаешь|(?:что|че|чо) (?:ты )?делаешь (?:сейчас|щас)|(?:что|че|чо) (?:ты )?(?:сейчас|щас) делаешь|какая (?:у тебя )?задача|чем занят сейчас|(?:что|че|чо) (?:ты )?стоишь|почему (?:ты )?стоишь).*"))return Query.ACTIVITY;
        if(s.matches(".*(?:как дела|как ты там|как ты себя|как здоровье|как поживаешь|как сам|сколько (?:у тебя )?хп|ты жив).*"))return Query.HEALTH;
        if(s.matches("(?:(?:виктор|витя|алекс|борис|мира|лена|денис|viktor|alex|boris|mira|lena|denis) )?(?:привет|ку|дарова|здарова|здравствуйте|салам|хай)(?: (?:виктор|витя|алекс|борис|мира|лена|денис|viktor|alex|boris|mira|lena|denis))?"))return Query.GREETING;
        if(s.matches("(?:спасибо|спс|благодарю|спасибо тебе)"))return Query.THANKS;
        if(s.matches("(?:ок|окей|понял|поняла|ясно|ладно|хорошо|договорились|ага)"))return Query.ACK;
        return Query.NONE;
    }
    static String answer(Query q,String activity,int hp,int maxHp,int phase){
        return switch(q){
            case ACTIVITY -> activity;
            case HEALTH -> (hp*2<maxHp?"Потрепало, но пока держусь. ":hp<maxHp?"Немного ранен, держусь. ":"Жив, всё нормально. ")+activity;
            case PHASE -> (phase<0?"Точную фазу сейчас не вижу. ":"Сейчас фаза SRP "+phase+". ")+activity;
            case GREETING -> "Привет! На связи.";
            case THANKS -> "Не за что.";
            case ACK -> "Понял.";
            default -> "";
        };
    }
    static String work(SurvivorProgression.Task t,boolean enabled,boolean target,boolean expedition,boolean salvage,String search){
        if(!enabled)return "Автономная работа сейчас отключена.";
        if(salvage)return "Ищу припасы в найденном сундуке.";
        return switch(t){
            case WOOD -> target?"Добываю древесину.":expedition?"Иду искать древесину в другом месте.":search.startsWith("blocked")?"Не нашёл доступную древесину, ищу другой путь.":"Ищу доступную древесину.";
            case STONE -> target?"Добываю камень или руду.":expedition?"Ищу место для добычи камня или руды.":"Ищу доступные камень и руду.";
            case FOOD -> "Ищу еду.";
            case PLANKS -> "Готовлю доски.";
            case STICKS -> "Готовлю палки.";
            case BENCH -> "Готовлю верстак.";
            case PICKAXE,STONE_PICKAXE,AXE,SWORD -> "Готовлю базовые инструменты и оружие.";
            case SHELTER -> "Готовлю укрытие.";
            case IDLE -> "Сейчас выбираю следующую задачу.";
        };
    }
    static boolean badModelReply(String text){
        String s=SurvivorChatPolicy.normalize(text);
        return s.isBlank()||text.contains("|")||s.matches(".*(?:вот как я это сделал бы|твоя роль администратора|роль администратора позволяет|управлять сетевым миром|системные инструкции|как языковая модель|как ии модель|вот пример ответа|ответ персонажа).*");
    }
}
