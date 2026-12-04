package com.x4yi.automata.manhunt;

import java.util.function.Predicate;

/** Bounded, deterministic search for an ordinary human world-spawn fallback. */
final class HumanRespawnPolicy {
    record Site(int x,int y,int z){Site add(int dx,int dy,int dz){return new Site(x+dx,y+dy,z+dz);}}
    private static final int MAX_RADIUS=16, FATAL_RADIUS_SQ=64;
    private static final int[] HEIGHTS={0,1,-1,2,-2,4,-4,6,-6,8,-8,10,-10,12,-12};
    // At most the centre column and eight columns for each radius shell.
    static final int MAX_TESTS=(1+8*MAX_RADIUS)*HEIGHTS.length;
    private static final int[][] DIRECTIONS={{1,0},{-1,0},{0,1},{0,-1}};
    private HumanRespawnPolicy(){}
    static boolean safeSite(Site at,Predicate<Site> clean,Predicate<Site> stand,Predicate<Site> clearOfEntities){
        if(!stand.test(at))return false;
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(int y=-1;y<=1;y++){
            if(!clean.test(at.add(x,y,z)))return false;
        }
        int exits=0;
        for(int[] direction:DIRECTIONS){
            boolean passable=true;
            for(int step=1;step<=3;step++){
                if(!stand.test(at.add(direction[0]*step,0,direction[1]*step))){passable=false;break;}
            }
            if(passable&&++exits==2)return clearOfEntities.test(at);
        }
        return false;
    }
    static <T> boolean admitRecruit(T site,boolean vagrant,Predicate<T> safe){
        return site!=null&&(vagrant||safe.test(site));
    }
    static boolean usesSafeFallback(boolean vagrant,boolean bed,boolean escape){return !vagrant&&!bed&&!escape;}
    static Site select(Site origin,int radius,Site lastDeath,Predicate<Site> safe){
        int limit=Math.max(0,Math.min(MAX_RADIUS,radius));
        for(int ring=0;ring<=limit;ring++){
            for(int direction=0;direction<(ring==0?1:8);direction++){
                int dx=switch(direction){case 0,1,7->ring;case 3,4,5->-ring;default->0;};
                int dz=switch(direction){case 1,2,3->ring;case 5,6,7->-ring;default->0;};
                int x=origin.x()+dx,z=origin.z()+dz;
                if(lastDeath!=null){
                    long mx=(long)x-lastDeath.x(),mz=(long)z-lastDeath.z();
                    if(mx*mx+mz*mz<FATAL_RADIUS_SQ)continue;
                }
                for(int offset:HEIGHTS){
                    int y=origin.y()+offset;
                    if(y<1||y>253)continue;
                    var site=new Site(x,y,z);
                    if(safe.test(site))return site;
                }
            }
        }
        return null;
    }
}
