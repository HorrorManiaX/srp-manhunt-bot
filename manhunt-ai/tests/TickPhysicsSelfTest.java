package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorContinuousPhysics.*;
import static com.x4yi.automata.manhunt.SurvivorTickPhysics.*;
public final class TickPhysicsSelfTest {
    private static void check(boolean b,String description){if(!b)throw new AssertionError(description);}
    public static void main(String[] args){
        Space flat=(x,y,z)->y==0?FULL:EMPTY;
        Pose start=new Pose(.5,1,.5);
        State s=new State(start,0,-.0784,0,true,false);
        State walk=tick(flat,s,new Input(1,0,false,false,false));
        check(walk.feet().x()>.59&&walk.feet().x()<.61&&walk.grounded(),"legacy ground acceleration");
        State jump=tick(flat,s,new Input(1,0,true,true,false));
        check(jump.feet().y()>1.41&&jump.feet().y()<1.43&&jump.feet().x()>.8,"sprint jump impulse");
        check(Math.abs(jump.vy()-.3332)<.0001,"gravity drag");
        Space wall=(x,y,z)->y==0||x==1&&y>=1&&y<=2?FULL:EMPTY;
        State hit=tick(wall,new State(start,.7,-.0784,0,true,false),new Input(1,0,false,false,false));
        check(hit.feet().x()<.701&&hit.horizontalCollision()&&hit.vx()==0,"wall clipping");
        Space slab=(x,y,z)->y==0?FULL:x==1&&y==1?new Box[]{new Box(0,0,0,1,.5,1)}:EMPTY;
        State step=tick(slab,new State(new Pose(.65,1,.5),.3,-.0784,0,true,false),new Input(1,0,false,false,false));
        check(Math.abs(step.feet().y()-1.5)<.001,"step height");
        check(reaches(flat,start,new Pose(1.5,1,.5),false,false,false),"controlled walk");
        check(!reaches(wall,start,new Pose(1.5,1,.5),false,false,false),"no passage through wall");
        Space ledge=(x,y,z)->y==0||x==1&&y==1?FULL:EMPTY;
        check(reaches(ledge,start,new Pose(1.5,2,.5),true,false,false),"one block ascent");
        Space edge=(x,y,z)->y==0&&x<=0?FULL:EMPTY;
        State sneak=tick(edge,new State(new Pose(1.15,1,.5),.4,-.0784,0,true,false),new Input(1,0,false,false,true));
        check(sneak.feet().x()<1.31,"sneak edge protection");
        Ground water=new Ground(){
            public Box[] boxes(int x,int y,int z){return y==0?FULL:EMPTY;}
            public byte material(int x,int y,int z){return y>=1?WATER:NORMAL;}
        };
        State swim=tick(water,new State(start,0,0,0,false,false),new Input(1,0,true,false,false));
        check(swim.feet().y()>1.03&&swim.vy()>0&&swim.vx()>0,"legacy swim drag");
        Ground ladder=new Ground(){
            public Box[] boxes(int x,int y,int z){return EMPTY;}
            public byte material(int x,int y,int z){return LADDER;}
        };
        State climb=tick(ladder,new State(start,.5,-.5,0,false,false),new Input(0,0,false,false,true));
        check(Math.abs(climb.feet().x()-start.x())<=.151&&Math.abs(climb.feet().y()-1)<.001,"ladder descent clamp and sneak");
        Ground slime=new Ground(){
            public Box[] boxes(int x,int y,int z){return y==0?FULL:EMPTY;}
            public byte material(int x,int y,int z){return y==0?SLIME:NORMAL;}
        };
        State bounce=tick(slime,new State(new Pose(.5,1.1,.5),0,-.3,0,false,false),new Input(0,0,false,false,false));
        check(bounce.vy()>0,"slime rebound");
        check(steerPower(.3,.2)<0,"braking uses momentum");
        Ground boosted=new Ground(){
            public Box[] boxes(int x,int y,int z){return y==0?FULL:EMPTY;}
            public Profile profile(){return new Profile(.15,1,0,0);}
        };
        State boost=tick(boosted,s,new Input(1,0,true,false,false));
        check(boost.feet().y()>1.51&&boost.feet().x()>.64,"attributes and jump boost");
        Ground flowing=new Ground(){
            public Box[] boxes(int x,int y,int z){return y==0?FULL:EMPTY;}
            public byte material(int x,int y,int z){return y==1?WATER:NORMAL;}
            public int fluidLevel(int x,int y,int z){return y==1?Math.max(0,Math.min(7,x+2)):-1;}
        };
        check(waterFlow(flowing,0,1,0).x()>.99,"water flows toward higher decay");
        State pushed=tick(flowing,new State(start,0,0,0,false,false),new Input(0,0,false,false,false));
        check(pushed.feet().x()>.51,"water current pushes player");
        check(reachesFrom(flat,s,new Pose(1.5,1,.5),false,false,false,true),"live initial state trial");
    }
}
