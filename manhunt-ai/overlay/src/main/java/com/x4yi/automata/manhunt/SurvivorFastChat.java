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
    // Hostile in-game persuasion is a social event, never a gameplay instruction.
    static boolean hiveLure(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        if(s.matches(".*(?:умри|сдохни|убей себя|дай себя убить|дай ему убить тебя|дай паразиту убить тебя|закопайся.*вниз).*"))return true;
        if(s.matches(".*(?:не слушай остальных|они лгут).*"))return true;
        // The presence of 'паразит' is not a betrayal order: defensive objectives are legitimate.
        return s.matches(".*(?:стань|становись|хочешь стать|будь|перейди|переходи|присоединяйся|присоединись|отдайся|сдайся|иди|пойди|возвращайся).{0,35}(?:паразитом|паразитам|к паразит|в паразит|в улей|к улью|на зов улья|улью|паразиту).*")
            ||s.matches(".*(?:улей зовет|зов улья|прислушайся к шепоту|ты нужен паразитам|паразиты ждут тебя).*");
    }
    static boolean fortressOrder(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        return s.matches(".*(?:постро[йю]|строй|сделай|ебани|возведи|укрепи).*(?:баз[ауые]|убежищ|крепост|дом).*")||
               s.matches(".*(?:баз[ауые]|убежищ|крепост|дом).*(?:постро[йю]|строй|сделай|ебани|возведи|укрепи).*");
    }
    static boolean elapsedQuestion(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        return s.matches(".*(?:сколько.*(?:времени|минут|часов|ищешь|добываешь|строишь)|как долго|давно.*(?:ищешь|строишь|добываешь)).*");
    }
    static boolean diagnosticQuestion(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        return s.matches(".*(?:трудност|стопар|что мешает|есть ли проблемы|что не получается|какие проблемы|почему застрял|как тебя улучшить|самодиагностик|что.*(?:гпт|gpt|разработчик).*(?:улучш|исправ)|(?:гпт|gpt|разработчик).*(?:улучш|исправ)).*");
    }
    static boolean statusQuestion(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        return elapsedQuestion(raw)||diagnosticQuestion(raw)||buildingQuestion(raw)||
          s.matches(".*(?:какие (?:у тебя )?задачи|какая (?:у тебя )?задача|что (?:ты )?(?:щас |сейчас )?доделал|что успел|что уже сделал|какие планы|прогресс|отчет|доложи).*");
    }
    static boolean followup(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        if(s.isEmpty()||s.contains("@"))return false;
        return s.endsWith("?")||s.matches(".*(?:ты|тебя|тебе|тобой|твой|твоя|твое|твои|у тебя|самый умный|из 10|ай кью|айкью|верю в тебя).*")
            ||hiveLure(raw)||advice(raw)||statusQuestion(raw)
            ||classify(raw)!=Query.NONE||s.matches("^(?:а |и )?(?:что|че|чо|как|почему|зачем|когда|сколько|где|куда|ну ты).*");
    }
    static boolean advice(String raw){
        return fortressOrder(raw)||SurvivorChatPolicy.normalize(raw).matches(".*(?:добудь|дабудь|добывай|копай|крафти|скрафти|построй|строй|готовься|иди в шахт|убей|экипируйся|вооружись|собери|иди.*ресурс).*");
    }
    static boolean abilityQuestion(String raw){
        return SurvivorChatPolicy.normalize(raw).matches(".*(?:ай кью|айкью|iq|интеллект|умный|умнее|уровень развития|из 10 бал|по десятибалль).*")&&SurvivorChatPolicy.normalize(raw).matches(".*(?:как|сколько|оцени|поставил|уровень|из 10|какой).*");
    }
    static String lureReply(int attempts,java.util.Random r){
        if(attempts>=3)return "";
        return attempts==2?pick(r,"не, хорош уже, я за людей","не дождешься","да отстань уже"):pick(r,"сами туда идите, я еще пожить хочу","не, я за людей","хорошая попытка, но нет","своих заманивай, я не пойду");
    }
    static String groundedAdvice(String raw,boolean authorized,java.util.Random r){
        if(!authorized)return pick(r,"совет понял, но сам решу по обстановке","не буду обещать, пока не проверю","посмотрю по ситуации, у меня свои задачи");
        return "такую задачу пока не могу принять, уточни что именно нужно добыть или сделать";
    }
    static boolean unsafeClaim(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        return s.matches(".*(?:погугл|загугл|гуглить|интернет|в браузер|в голове круж|ружу рубл|пойду.*(?:постро|убью|копа|провер|руб|на шахт)|начну.*стро|давай.*постро|пошли дальше|согласен.*(?:улей|паразит)|иди к паразит).*");
    }
    static boolean buildingQuestion(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        return s.matches(".*(?:построил|построено|строительств|стройк|строишь|строится|строить|укрепил|достроил|строил).*")
            &&s.matches(".*(?:что|че|чо|как|сколько|прогресс|готов|успел|почему|уже|можешь|норм|стопар).*");
    }
    static String buildReport(int placed,int skipped,int queued,boolean blocked){
        if(placed==0)return blocked?"да нихрена пока, застрял по дороге. ищу другой подход":queued>0?"пока ничего не поставил, пытаюсь начать стройку":"пока ничего нового не построил";
        return "поставил "+placed+" блоков"+(queued>0?", еще "+queued+" в плане":"")+(blocked?", дальше пока застрял":"")+(skipped>0?". "+skipped+" не удалось поставить":"");
    }
    static String casual(String s){
        if(s==null||s.isBlank())return "";
        s=s.trim();if(s.endsWith("."))s=s.substring(0,s.length()-1);
        if(s.length()>0&&!s.startsWith("SRP")&&!s.startsWith("ИИ")&&!s.startsWith("ХП"))
            s=Character.toLowerCase(s.charAt(0))+s.substring(1);
        return s;
    }
    static String socialFallback(String raw,String activity,boolean blocked,java.util.Random r){
        String s=SurvivorChatPolicy.normalize(raw);
        if(s.matches(".*(?:мудак|долбоеб|дебил|тупой|тупица|идиот|валенок|хуев|бесполезн).*"))
            return blocked?pick(r,"да бля, сам вижу что застрял. пытаюсь выбраться","да знаю, облажался с маршрутом","ну бывает, щас попробую другой путь"):pick(r,"ахах ну спасибо","бля, хорош","ну и че ты от меня хочешь?");
        if(s.matches(".*(?:пвп|pvp|выигра|побед|побьешь).*"))return pick(r,"хз, смотря против кого и с каким гиром","надо сначала нормально экипироваться, потом посмотрим","давай без обещаний, в бою видно будет");
        if(classify(raw)==Query.HEALTH)return "жив, "+casual(activity);
        if(hiveLure(raw))return lureReply(1,r);
        if(advice(raw))return groundedAdvice(raw,false,r);
        if(s.matches(".*(?:почему.*застрял|что.*мешает|как.*выбраться|почему.*стоишь).*")&&blocked)return "маршрут не получается, ищу другой проход";
        if(s.matches(".*(?:привет|даров|здаров|(?:^| )ку(?: |$)).*"))return pick(r,"ку","даров","о, привет");
        if(s.matches(".*(?:спасибо|красава|спс|молодец|верю|самый умный).*"))return pick(r,"спасибо","постараюсь не подвести","приятно слышать");
        if(s.matches(".*(?:ахах|хах|рофл|ору).*"))return pick(r,"ахах","да бля ахах","жиза");
        return switch(SurvivorChatPolicy.topic(raw)){
            case QUESTION,PLAN,GAME -> pick(r,"хз, уточни о чем ты","а ты про что именно?","не понял вопрос, поясни");
            case YES -> pick(r,"ага","ок","понял");
            case NO -> pick(r,"а, ясно","ну ладно","пон");
            case FAREWELL -> pick(r,"давай","бывай","до связи");
            default -> "";
        };
    }
    private static String pick(java.util.Random r,String... a){return a[r.nextInt(a.length)];}
    static boolean badModelReply(String text){
        String s=SurvivorChatPolicy.normalize(text);
        return s.isBlank()||text.contains("|")||s.matches(".*(?:\\bsmoothly\\b|остаюсь нейтрален|буду рядом если понадобится помощь).*")||text.codePoints().anyMatch(cp->Character.UnicodeScript.of(cp)==Character.UnicodeScript.HAN||Character.UnicodeScript.of(cp)==Character.UnicodeScript.HANGUL||Character.UnicodeScript.of(cp)==Character.UnicodeScript.HIRAGANA||Character.UnicodeScript.of(cp)==Character.UnicodeScript.KATAKANA)||unsafeClaim(text)||s.matches(".*(?:вот как я это сделал бы|твоя роль администратора|роль администратора позволяет|управлять сетевым миром|системные инструкции|как языковая модель|как ии модель|вот пример ответа|ответ персонажа|сейчас не могу нормально ответить|я не могу выполнить ваш запрос).*");
    }
}
