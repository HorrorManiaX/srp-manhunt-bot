package com.x4yi.automata.manhunt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.x4yi.automata.manhunt.SurvivorContinuousPhysics.*;

final class ShallowCurrentNavigationTest {
    private static final Pose CORNER=new Pose(.699999988079071,6,.30000001192092896);
    private static final Pose WEST=new Pose(-.5,6,.5);
    private static final Pose SOUTH=new Pose(.5,6,1.5);
    private static final class Pool implements SurvivorTickPhysics.Ground{
        boolean deep,hole,blocked;
        public Box[] boxes(int x,int y,int z){
            if(x>=1||z==-1||y==5&&(!hole||x>=0)||blocked&&x<0&&y>=6&&y<=7)return FULL;
            return EMPTY;
        }
        public int fluidLevel(int x,int y,int z){
            if(y!=6||x>=1||z<0)return -1;
            if(deep)return 0;
            if(x==0&&z==0)return 5;
            if(x==0&&z==1||x==-1&&z==0)return 4;
            if(x==-1&&z==1)return 5;
            return 3;
        }
        public byte material(int x,int y,int z){return fluidLevel(x,y,z)>=0?SurvivorTickPhysics.WATER:SurvivorTickPhysics.NORMAL;}
    }
    @Test void opposingShallowCurrentHasCardinalEdgesWithoutForcedJump(){
        var pool=new Pool();
        var flow=SurvivorTickPhysics.waterFlow(pool,0,6,0);
        assertTrue(flow.x()>.6&&flow.z()<-.6);
        for(Pose target:new Pose[]{WEST,SOUTH}){
            assertTrue(swept(pool,CORNER,target));
            assertTrue(SurvivorTickPhysics.wadesShallow(pool,CORNER,target));
            assertTrue(SurvivorTickPhysics.swims(pool,CORNER,target));
        }
    }
    @Test void wadingDoesNotOpenDeepBlockedDropOrRaisedRoutes(){
        var pool=new Pool();
        pool.deep=true;assertFalse(SurvivorTickPhysics.wadesShallow(pool,CORNER,WEST));pool.deep=false;
        pool.hole=true;assertFalse(SurvivorTickPhysics.wadesShallow(pool,CORNER,WEST));pool.hole=false;
        pool.blocked=true;assertFalse(SurvivorTickPhysics.wadesShallow(pool,CORNER,WEST));pool.blocked=false;
        assertFalse(SurvivorTickPhysics.wadesShallow(pool,CORNER,new Pose(.5,7,1.5)));
    }
}
