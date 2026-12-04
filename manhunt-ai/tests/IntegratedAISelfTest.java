package com.x4yi.automata.manhunt;

import java.util.*;
import static com.x4yi.automata.manhunt.SurvivorRouteSearch.*;
import static com.x4yi.automata.manhunt.SurvivorProgression.*;

public final class IntegratedAISelfTest {
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    private static List<Edge> moves(Cell p){
        List<Edge> out=new ArrayList<>();
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            Cell q=new Cell(p.x()+d[0],p.y(),p.z()+d[1]);
            if(q.x()<-1||q.x()>6||q.z()<-3||q.z()>3)continue;
            if(q.x()==2&&Math.abs(q.z())<2)continue;
            out.add(new Edge(q,(byte)0,1));
        }
        return out;
    }
    private static Stock stock(int logs,int planks,int sticks,int stone,boolean bench,boolean pick,boolean stonePick){
        return new Stock(4,logs,planks,sticks,stone,bench,pick,stonePick,false,false,0,false);
    }
    public static void main(String[] args){
        Cell start=new Cell(0,52,0),goal=new Cell(4,52,0);
        Route route=find(IntegratedAISelfTest::moves,start,goal,512,2_000_000_000L,()->false);
        check(route.complete(),"wall detour did not reach goal");
        check(route.steps().size()==8,"wrong detour length "+route.steps().size());
        check(route.steps().stream().noneMatch(e->e.to().x()==2&&Math.abs(e.to().z())<2),"crossed wall");
        check(find(IntegratedAISelfTest::moves,start,goal,512,2_000_000_000L,()->true).steps().isEmpty(),"cancel ignored");
        check(!find(IntegratedAISelfTest::moves,start,goal,2,2_000_000_000L,()->false).complete(),"node bound ignored");
        Graph retreatCorridor=new Graph(){
            public boolean allowsDetour(){return true;}
            public List<Edge> edges(Cell c){
                return c.x()>-8?List.of(new Edge(new Cell(c.x()-1,c.y(),c.z()),(byte)0,1)):List.of();
            }
        };
        Route detour=find(retreatCorridor,start,goal,4,2_000_000_000L,()->false);
        check(!detour.complete()&&detour.steps().size()>=2&&detour.steps().get(0).to().x()==-1,"bounded detour away from goal");
        check(find(retreatCorridor,start,goal,512,2_000_000_000L,()->false).steps().isEmpty(),"exhausted dead end must not wander");
        SurvivorTaskChain tasks=new SurvivorTaskChain();
        Role role=Role.SUPPLIER;
        check(tasks.select(stock(0,0,0,0,false,false,false),role)==Task.WOOD,"empty inventory must gather wood");
        check(tasks.select(stock(2,0,0,0,false,false,false),role)==Task.PLANKS,"logs must become planks");
        check(tasks.select(stock(2,8,0,0,false,false,false),role)==Task.STICKS,"sticks");
        check(tasks.select(stock(2,6,4,0,false,false,false),role)==Task.BENCH,"bench");
        check(tasks.select(stock(2,2,4,0,true,false,false),role)==Task.PLANKS,"missing pickaxe planks");
        check(tasks.select(stock(2,6,4,0,true,false,false),role)==Task.PICKAXE,"wooden pickaxe");
        check(tasks.select(stock(2,3,2,0,true,true,false),role)==Task.STONE,"cobblestone");
        check(tasks.select(stock(2,3,2,3,true,true,false),role)==Task.STONE_PICKAXE,"stone pickaxe");
        check(tasks.select(stock(2,3,2,0,true,true,true),role)==Task.SWORD,"self defense");
        System.out.println("Integrated route and task-chain regression tests passed");
    }
}
