package com.x4yi.automata.manhunt;
import java.util.*;
import static com.x4yi.automata.manhunt.SurvivorChunkExplorePolicy.Chunk;
public final class ChunkExploreSelfTest {
    public static void main(String[] args){
        for(int r=1;r<=16;r++){
            var a=SurvivorChunkExplorePolicy.area(-5,8,r);
            if(a.size()!=1+2*r*(r+1)||new HashSet<>(a).size()!=a.size())throw new AssertionError("ring");
            final int rr=r;if(a.stream().anyMatch(c->Math.abs(c.x()+5)+Math.abs(c.z()-8)>rr))throw new AssertionError("bound");
        }
        var a=SurvivorChunkExplorePolicy.area(0,0,2);var visited=Set.of(new Chunk(0,0));var one=Set.of(new Chunk(2,0));
        if(SurvivorChunkExplorePolicy.remaining(a,visited,one,true)!=1||!SurvivorChunkExplorePolicy.choose(a,visited,one,true,Set.of(),0,0).equals(new Chunk(2,0)))throw new AssertionError("whitelist");
        if(SurvivorChunkExplorePolicy.choose(a,visited,one,true,one,0,0)!=null)throw new AssertionError("backoff");
        if(SurvivorChunkExplorePolicy.remaining(a,visited,one,false)!=a.size()-2)throw new AssertionError("blacklist");
        System.out.println("ChunkExploreSelfTest passed");
    }
}
