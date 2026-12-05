/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.x4yi.automata.manhunt;

import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * Server-independent adaptation of the Baritone v1.2.19 AStarPathFinder
 * and GoalXZ search/heuristic. Adapted for the Manhunt server snapshot.
 * No client singleton, input bindings or Minecraft classes.
 * Modified for Forge 1.12.2: immutable positions, bounded search, safe partial paths.
 */
public final class SurvivorRouteSearch {
    public record Cell(int x,int y,int z){}
    public record Edge(Cell to,byte action,double cost,double feetY){public Edge(Cell to,byte action,double cost){this(to,action,cost,to.y());}}
    public record Route(List<Edge> steps,boolean complete,int expanded){}
    public interface Graph {
        List<Edge> edges(Cell from);
        default boolean allowsDetour(){return false;}
        default double detourPenalty(Cell cell){return 0;}
    }
    private record State(Cell cell,int used){}
    private record Node(Cell cell,Node parent,Edge edge,double cost,double priority,int used){}
    private static final double[] COEFFICIENTS={1.5,2,2.5,3,4,5,10};
    private SurvivorRouteSearch(){}
    // Adapted from Baritone GoalXZ.calculate, normalized to cardinal move cost = 1.
    public static double horizontal(double xDiff,double zDiff){
        double x=Math.abs(xDiff),z=Math.abs(zDiff);
        double straight,diagonal;
        if(x<z){straight=z-x;diagonal=x;}else{straight=x-z;diagonal=z;}
        return diagonal*Math.sqrt(2)+straight;
    }
    private static double heuristic(Cell a,Cell b){return Math.max(horizontal(a.x-b.x,a.z-b.z),Math.abs(a.y-b.y));}
    public static Route find(Graph graph,Cell start,Cell goal,int limit,long nanos,BooleanSupplier cancelled){
        return find(graph,start,goal,limit,nanos,cancelled,Integer.MAX_VALUE);
    }
    public static Route find(Graph graph,Cell start,Cell goal,int limit,long nanos,BooleanSupplier cancelled,int scaffolds){
        return find(graph,start,new SurvivorGoals.Block(goal),limit,nanos,cancelled,scaffolds);
    }
    public static Route find(Graph graph,Cell start,SurvivorGoals.Goal goal,int limit,long nanos,BooleanSupplier cancelled,int scaffolds){
        long began=System.nanoTime();
        PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingDouble(Node::priority).thenComparing((a,b)->Double.compare(b.cost(),a.cost())));
        Map<Cell,List<Edge>> edgeCache=new HashMap<>();
        Map<Cell,NavigableMap<Integer,Double>> pareto=new HashMap<>();
        Map<State,Double> bestCost=new HashMap<>();
        double initial=goal.heuristic(start);
        Node root=new Node(start,null,null,0,initial,0),closest=root;
        Node[] partial=new Node[COEFFICIENTS.length];double[] partialScores=new double[partial.length];
        Arrays.fill(partial,root);Arrays.fill(partialScores,initial);
        open.add(root);bestCost.put(new State(start,0),0d);
        pareto.computeIfAbsent(start,k->new TreeMap<>()).put(0,0d);
        int expanded=0;Node detour=null,rootExit=null;double detourScore=Double.POSITIVE_INFINITY,rootExitScore=Double.POSITIVE_INFINITY;
        while(!open.isEmpty()&&expanded<limit){
            if(cancelled.getAsBoolean())return new Route(List.of(),false,expanded);
            if(expanded>0&&System.nanoTime()-began>=nanos)break;
            Node current=open.poll();
            if(current.cost!=bestCost.getOrDefault(new State(current.cell,current.used),Double.POSITIVE_INFINITY))continue;
            expanded++;
            if(goal.isInGoal(current.cell))return route(current,true,expanded);
            double h=goal.heuristic(current.cell);
            if(h<goal.heuristic(closest.cell))closest=current;
            // A stairwell entrance can initially lead AWAY from the destination. Only
            // use bounded detours when a budget-limited search has no closer frontier.
            if(graph.allowsDetour()&&current.parent!=null&&current.cost>=2&&h<=initial+8&&current.edge.action==0){
                double moved=Math.abs(current.cell.x-start.x)+Math.abs(current.cell.y-start.y)+Math.abs(current.cell.z-start.z);
                double score=h+current.cost*.18-Math.min(8,moved)*.8+graph.detourPenalty(current.cell);
                if(moved>=2&&score<detourScore){detourScore=score;detour=current;}
            }
            for(int i=0;i<partial.length;i++){
                double score=h+current.cost/COEFFICIENTS[i];
                if(score<partialScores[i]){partialScores[i]=score;partial[i]=current;}
            }
            for(Edge edge:edgeCache.computeIfAbsent(current.cell,graph::edges)){
                if(edge==null||edge.cost<=0||!Double.isFinite(edge.cost))continue;
                double cost=current.cost+edge.cost;
                int used=current.used+((edge.action==4||edge.action==5)?1:0);
                if(used>scaffolds)continue;
                State state=new State(edge.to,used);
                if(cost>=bestCost.getOrDefault(state,Double.POSITIVE_INFINITY))continue;
                // A cheaper arrival with at least as many scaffolds remaining dominates this state.
                var frontier=pareto.computeIfAbsent(edge.to,k->new TreeMap<>());
                boolean dominated=false;
                for(double other:frontier.headMap(used,true).values())if(other<=cost){dominated=true;break;}
                if(dominated)continue;
                var it=frontier.tailMap(used,true).entrySet().iterator();
                while(it.hasNext()){var old=it.next();if(old.getValue()>=cost){bestCost.remove(new State(edge.to,old.getKey()));it.remove();}}
                frontier.put(used,cost);
                bestCost.put(state,cost);
                Node candidate=new Node(edge.to,current,edge,cost,cost+goal.heuristic(edge.to),used);
                open.add(candidate);
                // The expensive first physics expansion can consume the whole time
                // slice. Its successors are already validated edges: keep their
                // useful progress even if they have not been popped yet.
                double ch=goal.heuristic(candidate.cell);
                if(ch<goal.heuristic(closest.cell))closest=candidate;
                for(int i=0;i<partial.length;i++){
                    double score=ch+candidate.cost/COEFFICIENTS[i];
                    if(score<partialScores[i]){partialScores[i]=score;partial[i]=candidate;}
                }
                if(graph.allowsDetour()&&ch<=initial+4&&(edge.action==0||edge.action==9||edge.action==10)){
                    double moved=Math.abs(candidate.cell.x-start.x)+Math.abs(candidate.cell.y-start.y)+Math.abs(candidate.cell.z-start.z);
                    double score=ch+candidate.cost*.18-Math.min(8,moved)*.8+graph.detourPenalty(candidate.cell);
                    if(moved>=2&&score<detourScore){detourScore=score;detour=candidate;}
                    if(current==root&&moved>=1&&score<rootExitScore){rootExitScore=score;rootExit=candidate;}
                }
            }
        }
        if(cancelled.getAsBoolean())return new Route(List.of(),false,expanded);
        // As in Baritone, try several cost/heuristic coefficients for useful partial routes.
        for(int i=partial.length-1;i>=0;i--)if(partial[i]!=root&&goal.heuristic(partial[i].cell)<initial-1)return route(partial[i],false,expanded);
        if(closest!=root&&goal.heuristic(closest.cell)<initial-.05)return route(closest,false,expanded);
        if(detour!=null&&!open.isEmpty())return route(detour,false,expanded);
        if(rootExit!=null&&expanded==1&&!open.isEmpty())return route(rootExit,false,expanded);
        return new Route(List.of(),false,expanded);
    }
    private static Route route(Node end,boolean complete,int expanded){
        ArrayList<Edge> edges=new ArrayList<>();
        for(Node n=end;n.parent!=null;n=n.parent)edges.add(n.edge);
        Collections.reverse(edges);
        return new Route(List.copyOf(edges),complete,expanded);
    }
}
