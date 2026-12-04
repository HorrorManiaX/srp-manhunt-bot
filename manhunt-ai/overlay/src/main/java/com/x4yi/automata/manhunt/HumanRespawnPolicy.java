package com.x4yi.automata.manhunt;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Strict respawn verification and incremental sampling confined to already loaded terrain. */
final class HumanRespawnPolicy {
    record Site(int x,int y,int z){Site add(int dx,int dy,int dz){return new Site(x+dx,y+dy,z+dz);}}
    record FatalSite(Site site,boolean repeated) {}
    static final int COLUMNS_PER_PASS=16, MAX_RADIUS=128, MAX_HEIGHTS=39;
    private static final int[] BELTS={16,32,56,80,104,MAX_RADIUS};
    private static final int[][] DIRECTIONS={{1,0},{-1,0},{0,1},{0,-1}};
    private static final List<List<Site>> OFFSETS=offsets();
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
    static boolean avoids(Site at,List<FatalSite> deaths){
        for(FatalSite death:deaths){
            long dx=(long)at.x()-death.site().x(),dz=(long)at.z()-death.site().z();
            int radius=death.repeated()?18:8;
            if(dx*dx+dz*dz<(long)radius*radius)return false;
        }
        return true;
    }
    static <T> boolean admitRecruit(T site,boolean vagrant,Predicate<T> safe){
        return site!=null&&(vagrant||safe.test(site));
    }
    private static List<List<Site>> offsets(){
        var out=new ArrayList<List<Site>>();
        int previous=0;
        for(int limit:BELTS){
            var band=new ArrayList<Site>();
            for(int x=-limit;x<=limit;x+=4)for(int z=-limit;z<=limit;z+=4){
                int d=Math.max(Math.abs(x),Math.abs(z));
                if(d>previous)band.add(new Site(x,0,z));
            }
            // Stable permutation makes every pass cover several directions.
            java.util.Collections.shuffle(band,new java.util.Random(0x5A1E+limit));
            out.add(List.copyOf(band));previous=limit;
        }
        return List.copyOf(out);
    }
    private static Site column(Site origin,long sample){
        // Half of the budget stays local; the remainder visits the other belts in rotation.
        long q=Math.floorDiv(sample,2);
        int band=(sample&1)==0?0:1+Math.floorMod(q,BELTS.length-1);
        var offsets=OFFSETS.get(band);
        long step=(band==0?q:Math.floorDiv(q,BELTS.length-1));
        long cycle=Math.floorDiv(step,offsets.size());
        Site offset=offsets.get(Math.floorMod(step,offsets.size()));
        int jx=(offset.x()==MAX_RADIUS?0:Math.floorMod(cycle,4));
        int jz=(offset.z()==MAX_RADIUS?0:Math.floorMod(Math.floorDiv(cycle,4),4));
        return origin.add(offset.x()+jx,0,offset.z()+jz);
    }
    /** The height callback returns -1 for unloaded columns; no other callback is then invoked. */
    static Site search(Site origin,long pass,List<FatalSite> deaths,ToIntFunction<Site> loadedSurface,Predicate<Site> safe){
        for(int i=0;i<COLUMNS_PER_PASS;i++){
            Site col=column(origin,pass*COLUMNS_PER_PASS+i);
            if(!avoids(col,deaths))continue;
            int surface=loadedSurface.applyAsInt(col);
            if(surface<0)continue;
            // Sample exact street/floor heights, including under rooftops, not only +/-4.
            int[] heights=new int[MAX_HEIGHTS];
            int count=0;
            for(int layer=0;layer<=12;layer++){
                count=add(heights,count,origin.y()+layer);
                if(layer!=0)count=add(heights,count,origin.y()-layer);
                count=add(heights,count,surface-layer);
            }
            count=add(heights,count,surface-16);
            for(int k=0;k<count;k++){
                var site=new Site(col.x(),heights[k],col.z());
                if(safe.test(site))return site;
            }
        }
        return null;
    }
    private static int add(int[] heights,int count,int y){
        if(y<1||y>253)return count;
        for(int i=0;i<count;i++)if(heights[i]==y)return count;
        heights[count]=y;return count+1;
    }
}
