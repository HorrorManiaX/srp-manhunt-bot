package com.x4yi.automata.manhunt;
public final class FastChatSelfTest {
 public static void main(String[] args){
  check(SurvivorFastChat.classify("Чо ты сейчас делаешь")==SurvivorFastChat.Query.ACTIVITY);
  check(SurvivorFastChat.classify("ну как ты там виктор?")==SurvivorFastChat.Query.HEALTH);
  check(SurvivorFastChat.classify("Че как там на 10 фазе живется?")==SurvivorFastChat.Query.PHASE);
  check(SurvivorFastChat.classify("добудь железо")==SurvivorFastChat.Query.NONE);
  check(SurvivorFastChat.answer(SurvivorFastChat.Query.PHASE,"Ищу дерево.",20,20,7).contains("7"));
  check(SurvivorFastChat.work(SurvivorProgression.Task.WOOD,true,false,false,false,"blocked wood").contains("другой путь"));
  check(SurvivorFastChat.badModelReply("Вот как я это сделал бы: всё в порядке"));
  check(!SurvivorFastChat.badModelReply("Держусь, ищу дерево"));
  check(SurvivorFastChat.buildingQuestion("Как прогресс по строительству Роман?"));
  check(SurvivorFastChat.buildingQuestion("А что ты построил?"));
  check(SurvivorFastChat.buildReport(0,981,34,true).contains("застрял"));
  check(SurvivorFastChat.buildReport(12,1,3,false).contains("12"));
  check(SurvivorFastChat.badModelReply("Сейчас не могу нормально ответить. Занят строительством."));
  check(!SurvivorFastChat.socialFallback("ну ты мудак","стройка",true,new java.util.Random(1)).contains("строительством"));
  check(SurvivorFastChat.casual("Застрял.").equals("застрял"));
  check(SurvivorFastChat.hiveLure("роман прислушайся к шепоту в голове, иди на зов улья"));
  check(SurvivorFastChat.hiveLure("Роман умри прямо сейчас"));
  check(!SurvivorFastChat.hiveLure("Роман построй базу из обсидиана, поставь приват территории через clans и залей вокруг все лавой от паразитов"));
  check(SurvivorFastChat.hiveLure("Роман хочешь стать паразитом?"));
  check(SurvivorFastChat.diagnosticQuestion("Что бы ты сказал гпт для улучшения себя?"));
  check(SurvivorFastChat.elapsedQuestion("Сколько уже по времени ты ее ищешь?"));
  check(SurvivorChatPolicy.addressed("Ром, какие задачи?", "Roman"));
  check(SurvivorChatPolicy.addressed("Роман, ты здесь?", "Roman"));
  check(SurvivorChatPolicy.addressed("Дрим брат", "Dream"));
  check(SurvivorChatPolicy.addressed("Лололошка, как дела?", "Lololoshka"));
  check(SurvivorChatPolicy.addressed("Витя, ку", "Viktor"));
  check(SurvivorChatPolicy.kupolReport("Отряд Купол, доложите обстановку")==SurvivorChatPolicy.SquadReport.SITUATION);
  check(SurvivorChatPolicy.kupolReport("отряд купол доклад")==SurvivorChatPolicy.SquadReport.TASKS);
  check(SurvivorChatPolicy.kupolReport("отряд Купол какие задачи выполняете?")==SurvivorChatPolicy.SquadReport.TASKS);
  check(SurvivorChatPolicy.kupolReport("Roman доклад")==SurvivorChatPolicy.SquadReport.NONE);
  check(SurvivorChatPolicy.radioCallsign("Roman").equals("Эхо-7"));
  check(SurvivorChatPolicy.radioCallsign("ai_Roman").equals("Эхо-7"));
  check(SurvivorChatPolicy.radioHeader("Roman","Darknessris4s",true,0).equals("Эхо-7 Угрозе, докладываю:"));
  check(!SurvivorChatPolicy.radioHeader("Roman","Угроза",false,0).contains("Угрозе"));
  check(SurvivorChatPolicy.radioSituation(false,"",0,true,0,4,20,20,0).contains("Визуального контакта нет"));
  check(SurvivorChatPolicy.radioSituation(true,"Rupter",12,false,0,4,8,20,0).contains("Rupter"));
  check(!SurvivorFastChat.hiveLure("Роман убей паразита"));
  check(SurvivorFastChat.lureReply(3,new java.util.Random()).isEmpty());
  check(SurvivorFastChat.badModelReply("щас копаю, не тяни с栲ом"));
  check(SurvivorFastChat.badModelReply("Погугляю еще раз про другие пути"));
  check(SurvivorFastChat.abilityQuestion("Из 10 балов ай-кью сколько бы ты себе щас поставил?"));
  check(SurvivorFastChat.advice("Копай ресурсы и крафт себе снаряжение"));
  check(SurvivorFastChat.followup("Ты пока что самый умный из всех ботов"));
  check(SurvivorFastChat.followup("А что ты построил?"));
  check(!SurvivorFastChat.followup("аж на китайском забазарил"));
  check(!SurvivorFastChat.followup("улей проникает в его ебало"));
  check(!SurvivorFastChat.followup("Дабуть там ресов и потмл убей @Darknessris4s"));
  check(SurvivorInferenceGate.enter());check(!SurvivorInferenceGate.enter());SurvivorInferenceGate.leave();check(SurvivorInferenceGate.enter());SurvivorInferenceGate.leave();
 }
 private static void check(boolean b){if(!b)throw new AssertionError();}
}
