package com.x4yi.automata.manhunt;
public final class StaffChatTest {
 public static void main(String[] args){
  check(SurvivorStaffChat.parse("ты где блять")==SurvivorStaffChat.Request.LOCATION);
  check(SurvivorStaffChat.parse("Виктор сука хуле ты не помогаешь")==SurvivorStaffChat.Request.HELP);
  check(SurvivorStaffChat.parse("ДЕЛАЙ ЧТО НИБУДЬ")==SurvivorStaffChat.Request.RESUME);
  check(SurvivorStaffChat.parse("добудь 32 железа")==SurvivorStaffChat.Request.NONE);
  check(SurvivorFastChat.badModelReply("Я понял | место лучше не светить"));
 }
 static void check(boolean b){if(!b)throw new AssertionError();}
}
