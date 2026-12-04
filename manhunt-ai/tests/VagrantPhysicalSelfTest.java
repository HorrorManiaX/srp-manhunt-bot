package com.x4yi.automata.manhunt;
public final class VagrantPhysicalSelfTest {
    private static void must(boolean condition){if(!condition)throw new AssertionError();}
    public static void main(String[] args) {
        var watch=new VagrantPatrolPolicy.Recovery();
        must(!watch.observe(1,false,0,58.2,0));
        must(!watch.observe(2,true,0,58.2,0));
        must(!watch.observe(81,true,0,58.2,0));
        must(watch.observe(82,true,0,58.2,0));
        must(!watch.escalated());
        must(watch.mayTry(82));
        watch.attempted(82,false);
        must(!watch.mayTry(83));
        must(watch.mayTry(92));
        watch.attempted(92,true);
        must(!watch.mayTry(111));
        must(watch.mayTry(112));
        must(watch.observe(162,true,0,58.2,0));
        must(watch.escalated());
        must(!watch.observe(242,true,0,58.2,0)); // Persistent failures back off.
        must(!watch.observe(761,true,0,58.2,0));
        must(watch.observe(762,true,0,58.2,0));
        must(!watch.observe(763,true,0,57.7,0)); // Legal vertical movement is progress.
        must(!watch.escalated());
        must(!watch.mayTry(763)); // Exit recovery immediately after real movement.
        must(!watch.observe(820,false,0,57.7,0)); // Explicit hold or close-range fight.
        must(!watch.observe(900,true,0,57.7,0));
        must(!watch.observe(955,true,0.4,57.7,0)); // Within one block still counts.
        must(!watch.observe(1034,true,0.4,57.7,0));
        must(watch.observe(1035,true,0.4,57.7,0));
        must(!watch.escalated());
        System.out.println("Vagrant physical recovery: 25 checks passed");
    }
}
