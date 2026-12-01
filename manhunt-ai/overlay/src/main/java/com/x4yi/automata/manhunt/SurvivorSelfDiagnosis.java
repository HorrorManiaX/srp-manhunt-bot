package com.x4yi.automata.manhunt;
/** Evidence-based development feedback. No LLM inference, world access or speculative bug claims. */
final class SurvivorSelfDiagnosis {
    record Counters(int mined,int crafted,int placed,int explored,int loot,int deaths){}
    record Sample(long tick,Counters counters,int emptyRoutes,int resets,int timeouts,int woodSeen,int woodDenied,int woodUnreachable,
                  int wood,int planks,boolean tools,String task,String chain,String search,String neural,boolean enabled,boolean stressed){}
    record Finding(String code,String evidence,String suggestion){}
    private Sample start,last;
    private Finding latest;
    private long window=2400;
    private static int delta(int a,int b){return Math.max(0,b-a);}
    private static int progress(Sample a,Sample b){
        return delta(a.counters.mined,b.counters.mined)+delta(a.counters.crafted,b.counters.crafted)+delta(a.counters.placed,b.counters.placed)+delta(a.counters.loot,b.counters.loot);
    }
    Finding latest(){return latest;}
    // Keep diagnostics factual, but speak as a frustrated player rather than a log formatter.
    static String chat(Finding f,int variant){
        int v=Math.floorMod(variant,3);
        String opening=switch(f.code()){
            case "PROGRESS" -> switch(v){case 0->"Угроза, о, дело пошло.";case 1->"Угроза, наконец-то есть прогресс.";default->"Угроза, потихоньку вывожу.";};
            case "WOOD" -> switch(v){case 0->"Угроза, бля, с деревом какая-то хуйня.";case 1->"Угроза, я заебался искать дерево.";default->"Угроза, походу поиск дерева надо улучшать.";};
            case "ROUTE" -> switch(v){case 0->"Угроза, бля, я опять туплю с маршрутами.";case 1->"Угроза, поиск пути какую-то хуйню творит.";default->"Угроза, глянь мой код навигации, я застреваю.";};
            case "TOOL" -> "Угроза, бля, с выбором инструмента беда.";
            case "HARVEST" -> "Угроза, не получается сломать блок, игра отклоняет добычу.";
            case "SURVIVAL" -> "Угроза, бля, меня опять убивают.";
            case "LOAD" -> "Угроза, походу меня душит нагрузка.";
            case "NEURAL" -> "Угроза, бля, мой планировщик до сих пор не ответил.";
            default -> switch(v){case 0->"Угроза, бля, я застрял в развитии.";case 1->"Угроза, что-то у меня всё встало.";default->"Угроза, глянь мой код, я опять топчусь на месте.";};
        };
        return opening+" "+f.evidence().replace("игров. сек.","игровых секунд");
    }
    static String routeChat(String msg,int stuck,int idle,int rejected,String last){return msg+" Всего: движение "+stuck+", ожидание "+idle+", шаги "+rejected+". Последнее: "+last+".";}
    static String request(Finding f,int variant){
        if(f.code().equals("PROGRESS"))return "";
        return switch(Math.floorMod(variant,3)){
            case 0 -> "Закинь это в GPT. "+f.suggestion();
            case 1 -> "Давай поправим код: "+f.suggestion();
            default -> "Глянь с GPT, где косяк. "+f.suggestion();
        };
    }
    Finding observe(Sample b){
        last=b;
        if(!b.enabled){start=null;latest=null;return null;}
        if(start==null||b.tick<start.tick){start=b;return null;}
        if(b.tick-start.tick<window)return null;
        Sample a=start;start=b;
        int routes=delta(a.emptyRoutes,b.emptyRoutes),resets=delta(a.resets,b.resets),timeouts=delta(a.timeouts,b.timeouts);
        int seen=delta(a.woodSeen,b.woodSeen),denied=delta(a.woodDenied,b.woodDenied),unreachable=delta(a.woodUnreachable,b.woodUnreachable);
        int done=progress(a,b),explored=delta(a.counters.explored,b.counters.explored),deaths=delta(a.counters.deaths,b.counters.deaths);
        String interval="За "+((b.tick-a.tick)/20)+" игров. сек. ";
        if(deaths>0)latest=new Finding("SURVIVAL",interval+"смертей: "+deaths+".","Проверить SurvivorBrain, SRP-уклонение и условия отхода.");
        else if(b.stressed&&done==0)latest=new Finding("LOAD",interval+"нет добычи, крафта и строительства; AI в degraded.","Проверить бюджет тика, арбитраж задач и нагрузку Ollama.");
        else if(routes+resets+timeouts>=5&&done==0)latest=new Finding("ROUTE",interval+"нет новых добытых/скрафченных/поставленных предметов; пустых путей "+routes+", сбросов "+resets+", таймаутов "+timeouts+".","Проверь SurvivorPlayer.followPath, таймер застревания и выбор точки подхода в SurvivorWork.");
        else if(done==0&&b.search.startsWith("tool cannot harvest"))latest=new Finding("TOOL",interval+"не удалось добыть блок: неподходящий инструмент.","Проверить SurvivorWork и подбор инструмента EquipmentSelector.");
        else if(done==0&&(b.search.startsWith("left-click denied")||b.search.startsWith("harvest denied")))latest=new Finding("HARVEST",interval+"добыча отклонена игровым взаимодействием.","Проверить ForgeHooks и права SurvivorPermissions; защиту не отключать.");
        else if(done==0&&"WOOD".equals(b.task)&&b.wood+b.planks==0){
            String evidence=interval+"нет древесины; проверок блоков "+seen+", запретов "+denied+", без точки подхода "+unreachable+", исследовано участков "+explored+".";
            latest=new Finding("WOOD",evidence,denied>0?"Проверить разрешённые источники древесины и SurvivorPermissions.":unreachable>0?"Проверить SurvivorWork.adjacent и поиск доступной стороны блока.":"Проверить поиск древесины и смену района в SurvivorWork.findResource.");
        }else if(done==0&&!"IDLE".equals(b.chain)){
            latest=new Finding("STALL",interval+"нет добычи, крафта, строительства и лута; задача "+b.task+", цепочка "+b.chain+".","Проверить SurvivorTaskArbiter и SurvivorWork.plan; выяснить, какая зависимость блокирует задачу.");
        }else if(!b.tools&&!b.neural.contains("connected")&&!b.neural.contains("disabled")&&b.neural.contains("not contacted")){
            latest=new Finding("NEURAL",interval+"стратегическая модель ещё не ответила.","Проверить SurvivorNeuralPlanner и доступность Ollama; замерить генерацию.");
        }else if(done>0){
            latest=new Finding("PROGRESS",interval+"добыто блоков "+delta(a.counters.mined,b.counters.mined)+", крафтов "+delta(a.counters.crafted,b.counters.crafted)+", установлено блоков "+delta(a.counters.placed,b.counters.placed)+", подборов "+delta(a.counters.loot,b.counters.loot)+".","Продолжаю. Причина для исправления по этому интервалу не подтверждена.");
        }else latest=null;
        return latest;
    }
}
