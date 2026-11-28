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
        System.out.println("Server goal forms and composite/retreat A* passed");
    }
}