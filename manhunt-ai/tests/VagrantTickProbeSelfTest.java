package com.x4yi.automata.manhunt;
public final class VagrantTickProbeSelfTest {
    private static void must(boolean condition){if(!condition)throw new AssertionError();}
    public static void main(String[] args) {
        VagrantTickProbe p=new VagrantTickProbe();
        p.begin(0,0,0,.15);
        must(p.finish(0,0,0,.15).startsWith("NO_LIVING_UPDATE "));
        p.begin(0,0,0,.15);p.living=true;
        must(p.finish(0,0,0,.15).startsWith("NO_TRAVEL "));
        p.begin(0,0,0,.15);p.living=p.travel=true;
        must(p.finish(0,0,0,.15).startsWith("NO_MOVE "));
        p.begin(0,0,0,.15);p.living=p.travel=p.move=true;
        must(p.finish(0,0,0,-.08).startsWith("MOVE_NO_DELTA "));
        p.begin(0,0,0,.15);p.living=p.travel=p.move=p.moved=true;
        must(p.finish(0,0,0,.15).startsWith("POSITION_RESET "));
        p.begin(0,0,0,.15);p.living=p.travel=p.move=p.moved=true;
        must(p.finish(0,.15,0,.07).startsWith("POSITION_CHANGED "));
        System.out.println("Vagrant tick probe: six stage distinctions passed");
    }
}
