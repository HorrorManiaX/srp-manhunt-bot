package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorNeuralPolicy.*;
import static com.x4yi.automata.manhunt.SurvivorProgression.*;
import java.util.EnumSet;
public final class NeuralSelfTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        Stock novice=new Stock(4,0,0,0,0,false,false,false,false,false,0,false);
        check(available(novice,true,0,0,0,true,true,true).equals(EnumSet.of(Goal.DEFAULT)));
        Stock ready=new Stock(4,0,4,4,0,true,true,true,true,true,15,false);
        var allowed=available(ready,true,0,0,0,true,true,true);
        check(allowed.size()==8);
        check(validate("IRON",allowed)==Goal.IRON);
        check(validate("/give @a diamond",allowed)==Goal.DEFAULT);
        check(validate("IRON",available(ready,false,0,0,0,true,true,true))==Goal.DEFAULT);
        check(!available(ready,true,0,0,0,true,true,false).contains(Goal.FORTIFY));
        check(!available(ready,true,16,12,24,true,false,true).contains(Goal.COAL));
        check(validate(null,allowed)==Goal.DEFAULT);
        check(!completed(Goal.IRON,ready,0,11,0,false));
        check(completed(Goal.IRON,ready,0,12,0,false));
        System.out.println("Neural goal gating tests passed");
    }
}
