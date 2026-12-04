package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorRouteSearch.Cell;
public final class GoalOrderSelfTest {
    public static void main(String[] args){
        Cell start=new Cell(10,64,10);
        for(String spec:new String[]{"block 20 64 10","adjacent 20 64 10","two 20 64 10","near 20 64 10 3","xz 20 10","y 72","away 10 64 10 10","direction 1 0 16","axis 64","any 20 64 10 30 64 10"}){
            var g=SurvivorGoalOrder.parse(spec,start);
            if(!g.predicate().isInGoal(g.anchor()))throw new AssertionError(spec);
        }
        for(String spec:new String[]{"direction 1 1 10","y 0","near 0 64 0 99","any 0 64 0","xz 30000000 0","bad"}){
            try{SurvivorGoalOrder.parse(spec,start);throw new AssertionError(spec);}catch(IllegalArgumentException expected){}
        }
        System.out.println("GoalOrderSelfTest passed");
    }
}
