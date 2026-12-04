package com.x4yi.automata.manhunt;
public final class AdminSelfTest {
    public static void main(String[] args){
        check(SurvivorAdminPolicy.parse("Виктор, хочу чтобы ты прошел сборку, добыл материалы, прошел финальную битву и научился крафтить пушки").kind()==SurvivorAdminPolicy.Kind.CAMPAIGN);
        check(SurvivorAdminPolicy.parse("добудь 32 железа").count()==32);
        check(SurvivorAdminPolicy.parse("скрафти thermalexpansion:machine").kind()==SurvivorAdminPolicy.Kind.TECH);
        check(SurvivorAdminPolicy.parse("не добывай железо").kind()==SurvivorAdminPolicy.Kind.NONE);
        check(SurvivorAdminPolicy.parse("как дела?").kind()==SurvivorAdminPolicy.Kind.NONE);
        check(SurvivorAdminPolicy.parse("Роман ебани из обсы себе базу и залей вокруг лавой от паразитов").kind()==SurvivorAdminPolicy.Kind.FORTIFY);
        check(SurvivorAdminPolicy.parse("Роман построй базу из обсидиана").item().equals("minecraft:obsidian"));
        check(!SurvivorAdminPolicy.canReplace(0,0)&&!SurvivorAdminPolicy.canReplace(2,4)&&SurvivorAdminPolicy.canReplace(4,2));
    }
    private static void check(boolean value){if(!value)throw new AssertionError();}
}
