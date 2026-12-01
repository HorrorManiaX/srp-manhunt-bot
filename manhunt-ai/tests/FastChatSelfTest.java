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
  check(SurvivorInferenceGate.enter());check(!SurvivorInferenceGate.enter());SurvivorInferenceGate.leave();check(SurvivorInferenceGate.enter());SurvivorInferenceGate.leave();
 }
 private static void check(boolean b){if(!b)throw new AssertionError();}
}
