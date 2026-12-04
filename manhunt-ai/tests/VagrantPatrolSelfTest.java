package com.x4yi.automata.manhunt;
public final class VagrantPatrolSelfTest {
    private static void must(boolean condition){if(!condition)throw new AssertionError();}
    public static void main(String[] args){
        must(VagrantPatrolPolicy.scan(100,100,false,false,true));
        must(!VagrantPatrolPolicy.scan(101,140,false,false,true));
        must(!VagrantPatrolPolicy.scan(140,140,false,false,false));
        must(!VagrantPatrolPolicy.scan(139,140,true,false,true));
        must(VagrantPatrolPolicy.scan(139,140,true,true,true));
        must(VagrantPatrolPolicy.delay(false,true)>VagrantPatrolPolicy.delay(false,false));
        must(VagrantPatrolPolicy.samples(true)<VagrantPatrolPolicy.samples(false));
        System.out.println("Vagrant patrol scheduling: 7 checks passed");
    }
}
