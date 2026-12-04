package com.x4yi.automata.manhunt;
import java.util.LinkedHashMap;
import java.util.Map;

/** Server-independent visited-area memory, adapted from the exploration process:
 * prefer nearby unvisited cells, decay failed destinations and bound memory.
 */
public final class SurvivorExploreMemory {
    private record Cell(int x,int z){}
    private final Map<Cell,Integer> recent=new LinkedHashMap<>();
    private static Cell cell(int x,int z){return new Cell(Math.floorDiv(x,8),Math.floorDiv(z,8));}
    public void visit(int x,int z,int until){
        Cell key=cell(x,z);recent.remove(key);recent.put(key,until);
        while(recent.size()>256)recent.remove(recent.keySet().iterator().next());
    }
    public boolean recent(int x,int z,int age){return recent.getOrDefault(cell(x,z),Integer.MIN_VALUE)>age;}
    public int size(){return recent.size();}
}
