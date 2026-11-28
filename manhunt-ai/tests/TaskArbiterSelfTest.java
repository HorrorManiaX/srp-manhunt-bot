package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorTaskArbiter.*;
public class TaskArbiterSelfTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        var runner=new SurvivorTaskArbiter();
        check(choose(new Situation(true,true,true,true,true,true,true,true,true,true,true,true,true,true))==Chain.SURVIVAL);
        check(choose(new Situation(false,true,true,true,true,true,true,true,true,true,true,true,true,true))==Chain.COMBAT);
        check(choose(new Situation(false,false,false,true,true,true,true,true,true,true,true,true,true,true))==Chain.FOOD);
        check(choose(new Situation(false,false,false,false,false,false,false,true,true,true,true,true,true,true))==Chain.BUILD);
        check(choose(new Situation(false,false,false,false,false,false,false,false,false,false,true,true,true,true))==Chain.JOURNEY);
        check(runner.update(Chain.JOURNEY));long generation=runner.generation();
        check(!runner.update(Chain.JOURNEY)&&runner.generation()==generation);
        check(runner.update(Chain.FOOD)&&runner.generation()==generation+1);
        check(runner.update(Chain.JOURNEY)&&runner.generation()==generation+2);
        System.out.println("Task ownership, priority and resumption tests passed");
    }
}