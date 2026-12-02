package com.x4yi.automata.manhunt;
import java.util.BitSet;
/** Chunk-local connectivity of the conservative saved-world walking lattice. */
final class SurvivorAtlasTopology {
    static int cell(int x,int y,int z){return (y<<8)|(z<<4)|x;}
    private final char[] component=new char[65536];
    SurvivorAtlasTopology(BitSet stand,BitSet climb){
        BitSet usable=(BitSet)stand.clone();usable.or(climb);
        int[] queue=new int[65536];int id=0;
        for(int start=usable.nextSetBit(256);start>=0&&start<65024;start=usable.nextSetBit(start+1)){
            if(component[start]!=0)continue;
            int head=0,tail=0;component[start]=(char)++id;queue[tail++]=start;
            while(head<tail){
                int c=queue[head++],x=c&15,z=(c>>4)&15,y=c>>8;
                for(int d=0;d<4;d++){
                    int nx=x+(d==0?1:d==1?-1:0),nz=z+(d==2?1:d==3?-1:0);
                    if(nx<0||nx>15||nz<0||nz>15)continue;
                    for(int dy=-1;dy<=1;dy++){
                        int ny=y+dy;if(ny<=0||ny>=254)continue;
                        int q=cell(nx,ny,nz);
                        if(usable.get(q)&&component[q]==0){component[q]=(char)id;queue[tail++]=q;}
                    }
                }
                for(int dy:new int[]{-1,1}){
                    int ny=y+dy;if(ny<=0||ny>=254)continue;int q=cell(x,ny,z);
                    if(usable.get(q)&&component[q]==0&&(climb.get(c)||climb.get(q))){component[q]=(char)id;queue[tail++]=q;}
                }
            }
        }
    }
    int component(int x,int y,int z){return x<0||x>15||z<0||z>15||y<=0||y>=254?0:component[cell(x,y,z)];}
    int nearest(int x,int y,int z){
        int best=0,cost=Integer.MAX_VALUE;
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)for(int dy=-2;dy<=2;dy++){
            int c=component(x+dx,y+dy,z+dz),d=dx*dx+dz*dz+dy*dy*2;
            if(c!=0&&d<cost){best=c;cost=d;}
        }
        return best;
    }
}
