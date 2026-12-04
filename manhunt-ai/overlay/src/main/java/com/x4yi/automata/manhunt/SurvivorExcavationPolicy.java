package com.x4yi.automata.manhunt;
/** Bounded top-down serpentine stream, adapted from Automata ExcavationJob. */
final class SurvivorExcavationPolicy {
    static int size(int w,int h,int l){
        if(w<1||h<1||l<1||w>32||h>32||l>32||(long)w*h*l>8192)throw new IllegalArgumentException("Excavation exceeds 32 per axis or 8192 cells");
        return w*h*l;
    }
    static int[] offset(int index,int w,int h,int l){
        if(index<0||index>=size(w,h,l))throw new IllegalArgumentException("cursor");
        int layer=index/(w*l),row=(index/w)%l,x=index%w;
        return new int[]{row%2==0?x:w-1-x,h-1-layer,row};
    }
}
