package com.x4yi.automata.manhunt;
import java.util.Random;
import java.util.StringJoiner;
/** Common questions use actual game state, not language-model guesses. */
final class SurvivorFastChat {
    enum Query { NONE, ACTIVITY, HEALTH, PHASE, GREETING, THANKS, ACK }
    enum Context { NONE, BUILD, PROGRESS, PLAN, NAVIGATION, ACTIVITY, HEALTH, PHASE }
    /** Social parsing only. Never feed corrected words into an order or authority parser. */
    static String socialText(String raw,String name){
        String s=SurvivorChatPolicy.normalize(raw);
        if(name!=null&&!name.isBlank()){
            var out=new StringJoiner(" ");
            for(String token:s.split(" ")){
                String core=token.replace("?", "");
                if(!core.isEmpty()&&!SurvivorChatPolicy.addressed(core,name)&&!fuzzyAddressToken(core,name))out.add(token);
            }
            s=out.toString();
        }
        return s.replaceAll("(?U)\\b(?:ща|щя|щас|щаз|счас|сеичас)\\b","сейчас")
            .replaceAll("(?U)\\b(?:чо|че|чё|чево|чёво)\\b","что")
            .replaceAll("(?U)\\b(?:делаеш|делеш|делаиш)\\b","делаешь")
            .replaceAll("(?U)\\b(?:строиш|строеш)\\b","строишь")
            .replaceAll("(?U)\\b(?:построел|пастроил)\\b","построил")
            .replaceAll("(?U)\\b(?:застрялл|застял|застрял?)\\b","застрял")
            .replaceAll("(?U)\\b(?:првиет|превет|прив)\\b","привет")
            .replaceAll("(?U)\\b(?:скок|скока|сколька)\\b","сколько")
            .replaceAll("(?U)\\b(?:хепе|хпэ|hp)\\b","хп")
            .trim();
    }
    static boolean fuzzyAddress(String raw,String name){
        for(String token:SurvivorChatPolicy.normalize(raw).split(" ")){
            if(fuzzyAddressToken(token.replace("?", ""),name))return true;
        }
        return false;
    }
    private static boolean fuzzyAddressToken(String token,String name){
        // Typo matching is deliberately narrow; require @ for general names. An ordinary
        // word that happens to be similar to a nick must not trigger a response.
        String real=SurvivorChatPolicy.normalize(name);
        String t=token.startsWith("@")?token.substring(1):token;
        String russian=switch(real){
            case "roman" -> "роман";case "dream" -> "дрим";
            case "lololoshka" -> "лололошка";case "viktor","victor" -> "виктор";
            case "kn1ght" -> "кнайт";default -> "";
        };
        if(!token.startsWith("@"))return switch(real) {
            case "roman" -> t.equals("ромна")||t.equals("ромман");
            case "dream" -> t.equals("дриим")||t.equals("дримм");
            case "lololoshka" -> t.equals("лололошкаа")||t.equals("лолошька")||t.equals("лоллошка");
            case "kn1ght" -> t.equals("кнаит");
            default -> false;
        };
        return (real.length()>=5&&oneTypo(t,real))||(russian.length()>=4&&oneTypo(t,russian));
    }
    private static boolean oneTypo(String a,String b){
        if(a.equals(b)||Math.abs(a.length()-b.length())>1)return false;
        if(a.length()>b.length())return oneTypo(b,a);
        int i=0;while(i<a.length()&&a.charAt(i)==b.charAt(i))i++;
        if(a.length()<b.length())return a.substring(i).equals(b.substring(i+1));
        return a.substring(i+1).equals(b.substring(i+1))||
            i+1<a.length()&&a.charAt(i)==b.charAt(i+1)&&a.charAt(i+1)==b.charAt(i)&&a.substring(i+2).equals(b.substring(i+2));
    }
    static Query classify(String raw){
        String s=socialText(raw,null);
        if(s.matches(".*(?:фаз[аеуы]|этап эволюции|уровень эволюции|поколение паразитов).*")
            &&s.matches(".*(?:как|какая|какой|сколько|что|какую|живется|живешь).*"))return Query.PHASE;
        if(s.matches(".*(?:чем (?:ты )?занимаешься|чем (?:сейчас )?занят|что (?:ты )?(?:сейчас )?делаешь|что там делаешь|что сейчас по делам|какая (?:у тебя )?задача|почему (?:ты )?стоишь|что (?:ты )?стоишь|what (?:are )?you (?:doing|working on)).*"))return Query.ACTIVITY;
        if(s.matches(".*(?:как дела|как ты там|как ты себя|как здоровье|как поживаешь|как сам|как держишься|как хп|сколько (?:у тебя )?хп|ты жив|how (?:are you|much hp)).*"))return Query.HEALTH;
        if(s.matches("(?:(?:виктор|витя|алекс|борис|мира|лена|денис|viktor|alex|boris|mira|lena|denis) )?(?:привет|ку|дарова|здарова|здравствуйте|салам|хай|hello|hi|hey)(?: (?:виктор|витя|алекс|борис|мира|лена|денис|viktor|alex|boris|mira|lena|denis))?[?]*"))return Query.GREETING;
        if(s.matches("(?:спасибо|спс|благодарю|спасибо тебе|thanks|thx)[?]*"))return Query.THANKS;
        if(s.matches("(?:ок|окей|пон|понял|поняла|ясно|ладно|хорошо|договорились|ага|ok|got it)[?]*"))return Query.ACK;
        return Query.NONE;
    }
    static Context context(String raw,String name){
        String s=socialText(raw,name);
        if(buildingQuestion(s))return Context.BUILD;
        if(progressQuestion(s))return Context.PROGRESS;
        if(s.matches(".*(?:какие планы|что дальше|куда дальше|следующ(?:ая|ее|ий) (?:цель|дело|шаг)).*"))return Context.PLAN;
        if(s.matches(".*(?:трудност|стопар|застрял|что мешает|почему (?:ты )?стоишь|что не получается|с маршрутом).*"))return Context.NAVIGATION;
        return switch(classify(s)){
            case ACTIVITY->Context.ACTIVITY;case HEALTH->Context.HEALTH;case PHASE->Context.PHASE;default->Context.NONE;
        };
    }
    static boolean readOnlyQuestion(String raw,String name){
        String s=socialText(raw,name);
        return context(s,null)!=Context.NONE&&s.matches("(?:ну |а )?(?:как|что|чем|почему|сколько|какой|какая|какие|ты|есть ли|что за|how|what) .*");
    }
    static boolean progressQuestion(String s){
        return s.matches(".*(?:прогр[еэ]с{1,2}|что уд[ао]лось|что успел|что уже сделал|что получилось|что по итогам|сколько (?:всего )?добыл|сколько (?:всего )?скрафтил|сколько (?:всего )?поставил).*");
    }
    static boolean elliptical(String raw,String name){
        String s=socialText(raw,name);
        return s.length()<=64&&s.matches("(?:ну )?(?:(?:а |и )?(?:дальше|теперь|сейчас|как сейчас|как там|как оно|как там сейчас|как в итоге|что там|что в итоге|что сейчас|что теперь|получилось|есть результат|есть новости|без изменений|есть сдвиг|уже норм|все еще|все так же|получше)|ну что|ну как|уже|еще) *\\??");
    }
    static Context followupContext(String raw,String name,Context previous){
        return elliptical(raw,name)?previous:Context.NONE;
    }
    static boolean clarification(String raw){
        return socialText(raw,null).matches(".*(?:уточни|не понял вопрос|о чем именно|а ты про что|а что именно|можешь пояснить|а подробнее).*");
    }
    static String answer(Query q,String activity,int hp,int maxHp,int phase){
        return answer(q,activity,hp,maxHp,phase,SurvivorPersonality.Style.RESERVED,new Random(0));
    }
    static String answer(Query q,String activity,int hp,int maxHp,int phase,SurvivorPersonality.Style style,Random r){
        return switch(q){
            case ACTIVITY -> activity;
            case HEALTH -> (hp*2<maxHp?pick(r,"Потрепало, держусь","Сильно ранен","ХП мало"):hp<maxHp?pick(r,"Немного ранен","Есть ранения, но держусь","Царапины есть"):pick(r,"Цел","В порядке","Жив, без ранений"))+
                ", "+hp+"/"+maxHp+" ХП. "+activity;
            case PHASE -> (phase<0?pick(r,"Точную фазу не вижу. ","Фаза мне сейчас неизвестна. "):pick(r,"Сейчас фаза SRP "+phase+". ","SRP сейчас на фазе "+phase+". "))+activity;
            case GREETING -> switch(style){
                case FRIENDLY->pick(r,"о, привет!","ку, как сам?","здарова");
                case RESERVED->pick(r,"ку","на связи","привет");
                default->pick(r,"привет, слушаю","я тут, привет","на связи, что такое?");
            };
            case THANKS -> pick(r,"не за что","да без проблем","пожалуйста");
            case ACK -> pick(r,"понял","принято","ага");
            default -> "";
        };
    }
    static String contextAnswer(Context q,String activity,boolean blocked,int hp,int maxHp,int phase,
                                SurvivorPersonality.Style style,Random r,java.util.function.Function<String,String> facts){
        return switch(q){
            case BUILD -> facts.apply("что построил?");
            case PROGRESS -> facts.apply("прогресс");
            case PLAN -> facts.apply("какая следующая задача?");
            case NAVIGATION -> blocked?pick(r,"Пока застрял. Ищу обход.","Маршрут всё ещё не выходит, ищу другой проход."):pick(r,"Сейчас не застрял. ","Маршрут пока не отмечен как заблокированный. ")+activity;
            case HEALTH -> answer(Query.HEALTH,activity,hp,maxHp,phase,style,r);
            case PHASE -> answer(Query.PHASE,activity,hp,maxHp,phase,style,r);
            case ACTIVITY -> activity;
            default -> null;
        };
    }
    static String allyReply(String previous,String activity,int hp,int maxHp,SurvivorPersonality.Style style,Random r){
        String status=casual(activity);
        if(classify(previous)==Query.ACTIVITY)return status;
        if(hp*2<maxHp)return pick(r,"потрепало, "+status,"пока держусь, "+status);
        return style==SurvivorPersonality.Style.FRIENDLY?pick(r,"живой, "+status,"держусь, "+status):status;
    }
    static boolean mayRepeatReply(boolean addressedOrFollowup,boolean ambient){
        return addressedOrFollowup&&!ambient;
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
        String s=socialText(raw,null);
        return progressQuestion(s)||elapsedQuestion(raw)||diagnosticQuestion(raw)||buildingQuestion(raw)||
          s.matches(".*(?:какие (?:у тебя )?задачи|какая (?:у тебя )?задача|что (?:ты )?(?:щас |сейчас )?доделал|что успел|что уже сделал|какие планы|прогресс|отчет|доложи).*");
    }
    static boolean followup(String raw){
        String s=socialText(raw,null);
        if(s.isEmpty()||s.contains("@"))return false;
        return s.endsWith("?")||s.matches(".*(?:ты|тебя|тебе|тобой|твой|твоя|твое|твои|у тебя|самый умный|из 10|ай кью|айкью|верю в тебя).*")
            ||hiveLure(raw)||advice(raw)||statusQuestion(raw)
            ||classify(raw)!=Query.NONE||s.matches("^(?:а |и )?(?:что|че|чо|как|почему|зачем|когда|сколько|где|куда|ну ты|дальше|теперь|сейчас|получилось).*");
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
        String s=socialText(raw,null);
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
