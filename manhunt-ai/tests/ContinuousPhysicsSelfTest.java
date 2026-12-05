package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorContinuousPhysics.*;
public final class ContinuousPhysicsSelfTest {
    private static void check(boolean b,String description){if(!b)throw new AssertionError(description);}
    private static Pose p(double x,double y,double z){return new Pose(x,y,z);}
    public static void main(String[] args){
        Space flat=(x,y,z)->y==0?FULL:EMPTY;
        check(walk(flat,p(.5,1,.5),p(1.5,1,.5)),"flat");
        check(walk(flat,p(.83,1,.3),p(1.5,1,.5)),"noncentral start");
        Space carpet=(x,y,z)->y==0?FULL:x==1&&y==1?new Box[]{new Box(0,0,0,1,.0625,1)}:EMPTY;
        check(walk(carpet,p(.5,1,.5),p(1.5,1.0625,.5)),"carpet");
        Space slab=(x,y,z)->y==0?FULL:x==1&&y==1?new Box[]{new Box(0,0,0,1,.5,1)}:EMPTY;
        check(walk(slab,p(.5,1,.5),p(1.5,1.5,.5)),"half slab");
        Space stairs=(x,y,z)->y==0?FULL:x==1&&y==1?new Box[]{new Box(0,0,0,1,.5,1),new Box(.5,.5,0,1,1,1)}:EMPTY;
        check(walk(stairs,p(.5,1,.5),p(1.5,2,.5)),"two stair collision boxes");
        Space panel=(x,y,z)->y==0?FULL:x==1&&y==1?new Box[]{new Box(0,0,0,.1875,1,1)}:EMPTY;
        check(!swept(panel,p(.5,1,.5),p(1.5,1,.5)),"thin door cannot be tunneled");
        check(walk(panel,p(1.5,1,-.5),p(1.5,1,.5)),"parallel open door");
        Space hatch=(x,y,z)->y==0?FULL:x==1&&y==2?new Box[]{new Box(0,.8125,0,1,1,1)}:EMPTY;
        check(walk(hatch,p(.5,1,.5),p(1.5,1,.5)),"head clears upper hatch");
        Space lowHatch=(x,y,z)->y==0?FULL:x==1&&y==2?new Box[]{new Box(0,0,0,1,.1875,1)}:EMPTY;
        check(!walk(lowHatch,p(.5,1,.5),p(1.5,1,.5)),"head hits lower hatch");
        Space ledge=(x,y,z)->y==0||x==1&&y==1?FULL:EMPTY;
        check(jump(ledge,p(.5,1,.5),p(1.5,2,.5),false),"jump one block");
        Space gap=(x,y,z)->y==0&&(x<=0||x>=3)?FULL:EMPTY;
        check(jump(gap,p(.5,1,.5),p(3.5,1,.5),true),"two block gap");
        check(!walk(gap,p(.5,1,.5),p(3.5,1,.5)),"no walking over void");
        Space drop=(x,y,z)->y==0||x<=0&&y>=1&&y<=2?FULL:EMPTY;
        check(drop(drop,p(.5,3,.5),p(1.5,1,.5)),"two block drop");
        check(!drop(drop,p(.5,4,.5),p(1.5,1,.5)),"dangerous drop refused");
        Space fence=(x,y,z)->y==0?FULL:x==1&&y==1?new Box[]{new Box(.375,0,.375,.625,1.5,.625)}:EMPTY;
        check(!walk(fence,p(.5,1,.5),p(1.5,1,.5)),"fence collision");
        Space corner=(x,y,z)->y==0||x==1&&z==0&&y==1?FULL:EMPTY;
        check(!walk(corner,p(.5,1,.5),p(1.5,1,1.5)),"diagonal corner blocked");
    }
}
