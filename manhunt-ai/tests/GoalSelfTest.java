package com.x4yi.automata.manhunt;
import java.util.List;
import static com.x4yi.automata.manhunt.SurvivorRouteSearch.*;
import static com.x4yi.automata.manhunt.SurvivorGoals.*;
public final class GoalSelfTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        Cell p=new Cell(0,64,0);
        check(new Near(p,2).isInGoal(new Cell(1,65,1)));
        check(!new Near(p,2).isInGoal(new Cell(2,66,0)));
        check(new GetToBlock(p).isInGoal(new Cell(1,63,0)));
        check(new TwoBlocks(p).isInGoal(new Cell(0,63,0)));
        check(new Axis(64).isInGoal(new Cell(-4,64,4)));
        check(new XZ(0,0).isInGoal(new Cell(0,99,0)));
        check(new YLevel(64).isInGoal(new Cell(400,64,400)));
        check(new Inverted(new Block(p)).isInGoal(new Cell(1,64,0)));
        check(new RunAway(5,64,List.of(p)).isInGoal(new Cell(5,64,0)));
        check(!new RunAway(5,64,List.of(p)).isInGoal(new Cell(5,65,0)));
        check(new StrictDirection(p,1,0,5).isInGoal(new Cell(5,64,0)));
        Graph graph=c->c.x()<7?List.of(new Edge(new Cell(c.x()+1,c.y(),c.z()),(byte)0,1)):List.of();
        Goal goal=new Composite(List.of(new Block(new Cell(6,64,0)),new Block(new Cell(3,64,0))));
        Route r=find(graph,p,goal,100,1000000000L,()->false,0);
        check(r.complete()&&r.steps().size()==3);
        Route escape=find(graph,p,new RunAway(4,64,List.of(p)),100,1000000000L,()->false,0);
        check(escape.complete()&&escape.steps().size()==4);
        // A cheap arrival using a scaffold cannot dominate a more expensive arrival
        // preserving the only scaffold needed later. Conversely, walking cycles must
        // not cause duplicate expansion of dominated resource states.
        Cell a=new Cell(1,64,0),b=new Cell(0,64,1),c=new Cell(2,64,0),d=new Cell(3,64,0);
        Graph resources=q->q.equals(p)?List.of(new Edge(a,(byte)4,1),new Edge(b,(byte)0,2)):
            q.equals(b)?List.of(new Edge(a,(byte)0,2)):
            q.equals(a)?List.of(new Edge(c,(byte)4,1)):
            q.equals(c)?List.of(new Edge(d,(byte)0,1)):List.of();
        Route withBudget=find(resources,p,d,100,1000000000L,()->false,1);
        check(withBudget.complete()&&withBudget.steps().size()==4&&withBudget.steps().get(0).to().equals(b));
        // A stairwell may initially lead away from its goal.
        Cell landing=new Cell(-1,64,0),upper=new Cell(-1,65,0),exit=new Cell(0,65,0);
        Graph stairs=q->q.equals(p)?List.of(new Edge(landing,(byte)0,1)):
            q.equals(landing)?List.of(new Edge(upper,(byte)0,1)):
            q.equals(upper)?List.of(new Edge(exit,(byte)0,1)):List.of();
        check(find(stairs,p,exit,100,1000000000L,()->false,0).complete());
        System.out.println("Server goal forms, resource-dominance, stairwell detour and composite/retreat A* passed");
    }
}