package com.x4yi.automata.manhunt;

import static com.x4yi.automata.manhunt.SurvivorProgression.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Server port of the AltoClef task/subtask lifecycle (MIT, Adris Jautakas).
 * Parent goals persist while prerequisite tasks are recomputed from the actual inventory.
 * No MinecraftClient or global task runner; each survivor owns this chain.
 */
final class SurvivorTaskChain {
    private Node root;
    private final List<Task> active=new ArrayList<>();
    private record Need(Task task,int quantity){}
    private static final class Node {
        final Need need;
        Node child;
        Node(Need need){this.need=need;}
        Task tick(Stock stock,List<Task> path,int depth){
            path.add(need.task());
            if(depth>=8)return Task.IDLE;
            Need next=dependency(need,stock);
            if(next==null){child=null;return need.task();}
            // Preserve the current child if the parent still requests the same prerequisite.
            if(child==null||!child.need.equals(next))child=new Node(next);
            return child.tick(stock,path,depth+1);
        }
    }
    private static Need need(Task task,int quantity){return new Need(task,quantity);}
    private static Need planks(Stock s,int n){return s.planks()>=n?null:need(s.logs()>0?Task.PLANKS:Task.WOOD,n);}
    private static Need sticks(Stock s){return s.sticks()>=2?null:need(Task.STICKS,2);}
    private static Need bench(Stock s){return s.bench()?null:need(Task.BENCH,1);}
    private static Need dependency(Need n,Stock s){
        Need d;
        switch(n.task()){
            case STICKS: return planks(s,2);
            case BENCH: return planks(s,4);
            case PICKAXE:
                if((d=sticks(s))!=null)return d;
                if((d=bench(s))!=null)return d;
                return planks(s,3);
            case STONE:
                return s.pickaxe()?null:need(Task.PICKAXE,1);
            case STONE_PICKAXE:
                if(!s.pickaxe())return need(Task.PICKAXE,1);
                if(s.stone()<3)return need(Task.STONE,3);
                if((d=sticks(s))!=null)return d;
                return bench(s);
            case AXE:
                if(s.stone()<3)return need(Task.STONE,3);
                if((d=sticks(s))!=null)return d;
                return bench(s);
            case SWORD:
                if((d=sticks(s))!=null)return d;
                if((d=bench(s))!=null)return d;
                return s.stone()>=2?null:planks(s,2);
            case PLANKS: return s.logs()>0?null:need(Task.WOOD,1);
            default: return null;
        }
    }
    // Mandatory prerequisites only. Optional reserves and shelters must never restart
    // the campaign when a fully equipped bot spends its last plank or stick.
    Task selectBasic(Stock s){
        Need desired;
        if(!s.stonePickaxe())desired=need(Task.STONE_PICKAXE,1);
        else if(!s.sword())desired=need(Task.SWORD,1);
        else if(!s.axe())desired=need(Task.AXE,1);
        else if(!s.bench())desired=need(Task.BENCH,1);
        else desired=need(Task.IDLE,0);
        if(root==null||!root.need.equals(desired))root=new Node(desired);
        active.clear();return root.tick(s,active,0);
    }
    Task select(Stock s,Role role){
        // Food recovery is separately preemptive; never let missing food deadlock tool crafting.
        Need desired;
        if(!s.stonePickaxe())desired=need(Task.STONE_PICKAXE,1);
        else if(!s.sword())desired=need(Task.SWORD,1);
        else if(!s.axe())desired=need(Task.AXE,1);
        else if(!s.sheltered()&&role==Role.BUILDER&&s.blocks()>=15)desired=need(Task.SHELTER,1);
        else if(s.logs()<4&&s.planks()<16)desired=need(Task.WOOD,4);
        else if(s.stone()<16)desired=need(Task.STONE,16);
        else if(!s.sheltered()&&s.blocks()>=15)desired=need(Task.SHELTER,1);
        else desired=need(Task.IDLE,0);
        if(root==null||!root.need.equals(desired))root=new Node(desired);
        active.clear();return root.tick(s,active,0);
    }
    String status(){return active.toString();}
}
