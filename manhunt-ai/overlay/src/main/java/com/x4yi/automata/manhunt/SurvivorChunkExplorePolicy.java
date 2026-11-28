package com.x4yi.automata.manhunt;
import java.util.*;
/** Diamond-ring selection from Automatone ExploreProcess, bounded to a finite server area. */
final class SurvivorChunkExplorePolicy {
    record Chunk(int x,int z){}
    static List<Chunk> area(int cx,int cz,int radius){
        if(radius<1||radius>16)throw new IllegalArgumentException("explore radius");
        List<Chunk> a=new ArrayList<>();
        for(int d=0;d<=radius;d++)for(int dx=-d;dx<=d;dx++){
            int dz=d-Math.abs(dx);
            a.add(new Chunk(cx+dx,cz+dz));
            if(dz!=0)a.add(new Chunk(cx+dx,cz-dz));
        }
        return List.copyOf(a);
    }
    static boolean included(Chunk c,Set<Chunk> filter,boolean invert){return filter.contains(c)==invert;}
    static Chunk choose(List<Chunk> area,Set<Chunk> visited,Set<Chunk> filter,boolean invert,Set<Chunk> delayed,int x,int z){
        Chunk best=null;long score=Long.MAX_VALUE;
        for(Chunk c:area){
            if(visited.contains(c)||delayed.contains(c)||!included(c,filter,invert))continue;
            long d=Math.abs((long)c.x-x)+Math.abs((long)c.z-z);
            if(d<score){best=c;score=d;}
        }
        return best;
    }
    static int remaining(List<Chunk> area,Set<Chunk> visited,Set<Chunk> filter,boolean invert){
        int n=0;for(Chunk c:area)if(included(c,filter,invert)&&!visited.contains(c))n++;return n;
    }
}
