package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorPortalPolicy.*;
import static com.x4yi.automata.manhunt.SurvivorRouteSearch.*;
import java.util.*;
public final class PortalAndBudgetSelfTest {
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args){
        check(frame().size()==14&&new HashSet<>(frame()).size()==14,"14 unique frame blocks");
        check(interior().size()==6&&Collections.disjoint(frame(),interior()),"clear interior");
        var built=new HashSet<Offset>();
        for(var p:frame()){
            boolean supported=p.y()==-1||built.contains(new Offset(p.x(),p.y()-1,p.z()))||built.contains(new Offset(p.x(),p.y(),p.z()-1))||built.contains(new Offset(p.x(),p.y(),p.z()+1));
            check(supported,"unsupported frame position "+p);built.add(p);
        }
        Ray a=new Ray(0,0,1,1),b=new Ray(30,0,.7,1);
        var e=intersect(a,b);check(e!=null&&Math.abs(e.x()-100)<.001&&Math.abs(e.z()-100)<.001,"eye intersection");
        check(intersect(new Ray(0,0,1,0),new Ray(30,0,1,0))==null,"parallel eyes rejected");
        check(intersect(new Ray(0,0,1,0),new Ray(30,30,0,1))==null,"behind observer rejected");
        Cell start=new Cell(0,65,0),goal=new Cell(3,65,0);
        Graph graph=p->p.x()<3?List.of(new Edge(new Cell(p.x()+1,p.y(),0),(byte)5,7)):List.of();
        check(!find(graph,start,goal,100,1_000_000_000L,()->false,2).complete(),"budget cannot create third block");
        check(find(graph,start,goal,100,1_000_000_000L,()->false,3).complete(),"three actual building blocks sufficient");
        System.out.println("Portal geometry, eye triangulation and inventory-bounded scaffolding tests passed");
    }
}
