package com.x4yi.automata.manhunt;
public final class SrpSurvivalSelfTest{
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        for(String k:new String[]{"longarms","bolster","reeker","yelloweye","arachnida","summoner","manducater","devourer","tozoon","vermin","burrower","viscera"}){
            var p=SurvivorSrpKnowledge.profile("ada_"+k);
            check(p.avoidMelee());
            check(SurvivorSrpKnowledge.catastrophic(900,20,20,true));
            check(SurvivorSrpKnowledge.separation(900,20,20,p)>=36);
        }
        check(!SurvivorSrpKnowledge.catastrophic(20,2,20,false));
        check(SurvivorSrpKnowledge.catastrophic(20,12,20,false));
        check(SurvivorSrpKnowledge.closest(10,0,-1,0,12)<.001);
        check(SurvivorSrpKnowledge.closest(10,0,1,0,12)==10);
        check(SurvivorSrpKnowledge.margin(10,5,-1,0,2,12)==3);
        check(SurvivorSrpKnowledge.profile("wave").threat()==SurvivorSrpKnowledge.Threat.WAVE);
        check(SurvivorSrpKnowledge.profile("nadeball").threat()==SurvivorSrpKnowledge.Threat.PROJECTILE);
        System.out.println("SRP survival guide and trajectory checks passed");
    }
}
