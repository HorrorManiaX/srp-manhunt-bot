package com.x4yi.automata.manhunt;

import java.util.ArrayList;
import java.util.List;
import static com.x4yi.automata.manhunt.SurvivorContinuousPhysics.*;

/**
 * Legacy land-motion adaptation of PrismarineJS/prismarine-physics, MIT.
 * Reference: index.js, commit 1667e81126f6bc372510b8a60d429948c7cdfe4e,
 * moveEntity, moveEntityWithHeading and jump handling.
 * The world is an immutable server snapshot, not a Node.js process.
 * Legacy climbing, fluid and contact rules also adapted from Crefax/ghast v1_12/player.rs (MIT).
 * See META-INF/manhunt-ai/PrismarinePhysics-LICENSE.txt and Ghast-LICENSE-MIT.txt.
 */
public final class SurvivorTickPhysics {
    public record State(Pose feet,double vx,double vy,double vz,boolean grounded,boolean horizontalCollision){}
    public record Input(double x,double z,boolean jump,boolean sprint,boolean sneak,double vertical){
        public Input(double x,double z,boolean jump,boolean sprint,boolean sneak){this(x,z,jump,sprint,sneak,0);}
    }
    public static final byte NORMAL=0,WATER=1,LADDER=2,SOUL_SAND=3,SLIME=4,BED=5,WEB=6;
    public record Profile(double speed,int jumpBoost,int levitation,int depthStrider){
        public static final Profile VANILLA=new Profile(.1,0,0,0);
    }
    public interface Ground extends Space {
        default double slipperiness(int x,int y,int z){return .6;}
        default byte material(int x,int y,int z){return NORMAL;}
        default Profile profile(){return Profile.VANILLA;}
        default int fluidLevel(int x,int y,int z){return material(x,y,z)==WATER?0:-1;}
        default boolean blocksFluid(int x,int y,int z){return boxes(x,y,z).length>0;}
    }
    private static int floor(double d){return (int)Math.floor(d);}
    private static byte material(Space s,Pose p){return s instanceof Ground g?g.material(floor(p.x()),floor(p.y()+.001),floor(p.z())):NORMAL;}
    private static byte below(Space s,Pose p){return s instanceof Ground g?g.material(floor(p.x()),floor(p.y()-.001),floor(p.z())):NORMAL;}
    private static boolean touches(Space s,Box b,byte type){
        if(!(s instanceof Ground g))return false;
        for(int x=floor(b.x()+.001);x<=floor(b.X()-.001);x++)
            for(int y=floor(b.y()+.001);y<=floor(b.Y()-.001);y++)
                for(int z=floor(b.z()+.001);z<=floor(b.Z()-.001);z++)if(g.material(x,y,z)==type)return true;
        return false;
    }
    private static final double EPS=1e-7;
    private static final double WIDTH=.30000001192092896,HEIGHT_12=1.7999999523162842;
    private SurvivorTickPhysics(){}
    private static Box body(Pose p){return new Box(p.x()-WIDTH,p.y(),p.z()-WIDTH,p.x()+WIDTH,p.y()+HEIGHT_12,p.z()+WIDTH);}
    private static Box shift(Box b,double x,double y,double z){return new Box(b.x()+x,b.y()+y,b.z()+z,b.X()+x,b.Y()+y,b.Z()+z);}
    private static Box expand(Box b,double x,double y,double z){return new Box(b.x()+Math.min(0,x),b.y()+Math.min(0,y),b.z()+Math.min(0,z),b.X()+Math.max(0,x),b.Y()+Math.max(0,y),b.Z()+Math.max(0,z));}
    private static boolean overlap(double a,double A,double b,double B){return a<B-EPS&&A>b+EPS;}
    private static List<Box> collect(Space s,Box b){
        List<Box> out=new ArrayList<>(16);
        for(int x=(int)Math.floor(b.x());x<=(int)Math.floor(b.X());x++)
            for(int y=(int)Math.floor(b.y())-2;y<=(int)Math.floor(b.Y());y++)
                for(int z=(int)Math.floor(b.z());z<=(int)Math.floor(b.Z());z++)
                    for(Box q:s.boxes(x,y,z)){
                        Box w=shift(q,x,y,z);
                        if(w.X()>=b.x()-EPS&&w.x()<=b.X()+EPS&&w.Y()>=b.y()-EPS&&w.y()<=b.Y()+EPS&&w.Z()>=b.z()-EPS&&w.z()<=b.Z()+EPS)out.add(w);
                    }
        return out;
    }
    private static double clip(Box b,List<Box> obstacles,int axis,double d){
        for(Box q:obstacles){
            double lo,hi,L,H;
            if(axis==0){if(!overlap(b.y(),b.Y(),q.y(),q.Y())||!overlap(b.z(),b.Z(),q.z(),q.Z()))continue;lo=b.x();hi=b.X();L=q.x();H=q.X();}
            else if(axis==1){if(!overlap(b.x(),b.X(),q.x(),q.X())||!overlap(b.z(),b.Z(),q.z(),q.Z()))continue;lo=b.y();hi=b.Y();L=q.y();H=q.Y();}
            else{if(!overlap(b.x(),b.X(),q.x(),q.X())||!overlap(b.y(),b.Y(),q.y(),q.Y()))continue;lo=b.z();hi=b.Z();L=q.z();H=q.Z();}
            if(d>0&&hi<=L+EPS)d=Math.min(d,Math.max(0,L-hi));
            else if(d<0&&lo>=H-EPS)d=Math.max(d,Math.min(0,H-lo));
        }
        return d;
    }
    private record Move(Box box,double x,double y,double z){}
    private static Move ordinary(Box b,List<Box> obs,double x,double y,double z){
        y=clip(b,obs,1,y);b=shift(b,0,y,0);
        x=clip(b,obs,0,x);b=shift(b,x,0,0);
        z=clip(b,obs,2,z);b=shift(b,0,0,z);
        return new Move(b,x,y,z);
    }
    private static Move step(Box b,List<Box> obs,double x,double z,boolean wide){
        double up=clip(wide?expand(b,x,0,z):b,obs,1,.6);
        b=shift(b,0,up,0);
        x=clip(b,obs,0,x);b=shift(b,x,0,0);
        z=clip(b,obs,2,z);b=shift(b,0,0,z);
        double down=clip(b,obs,1,-up);b=shift(b,0,down,0);
        return new Move(b,x,up+down,z);
    }
    private static double norm(Move m){return m.x*m.x+m.z*m.z;}
    private static boolean changed(double a,double b){return Math.abs(a-b)>EPS;}
    private static double approachZero(double d){return Math.abs(d)<.05?0:d-Math.copySign(.05,d);}
    private static boolean supported(Space s,Box b,double x,double z){
        Box at=shift(b,x,0,z);return changed(clip(at,collect(s,expand(at,0,-.6,0)),1,-.6),-.6);
    }
    // Legacy horizontal flow: compare fluid decay against neighbours and the cell below an open edge.
    public static Pose waterFlow(Ground g,int x,int y,int z){
        int raw=g.fluidLevel(x,y,z);if(raw<0)return new Pose(0,0,0);
        int level=raw>=8?0:raw;double dx=0,dz=0,dy=0;
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            int nx=x+d[0],nz=z+d[1],other=g.fluidLevel(nx,y,nz);
            int diff=0;
            if(other>=0)diff=(other>=8?0:other)-level;
            else if(!g.blocksFluid(nx,y,nz)){
                int down=g.fluidLevel(nx,y-1,nz);if(down>=0)diff=(down>=8?0:down)-(level-8);
            }
            dx+=d[0]*diff;dz+=d[1]*diff;
            if(raw>=8&&(g.blocksFluid(nx,y,nz)||g.blocksFluid(nx,y+1,nz)))dy=-6;
        }
        double horizontal=Math.hypot(dx,dz);
        if(dy!=0&&horizontal>EPS){dx/=horizontal;dz/=horizontal;}
        double norm=Math.sqrt(dx*dx+dy*dy+dz*dz);
        return norm<EPS?new Pose(0,0,0):new Pose(dx/norm,dy/norm,dz/norm);
    }
    public static State tick(Space s,State state,Input input){
        Pose p=state.feet();Box b=body(p);
        Profile profile=s instanceof Ground g?g.profile():Profile.VANILLA;
        byte medium=material(s,p);boolean water=medium==WATER,climbing=medium==LADDER;
        double vx=Math.abs(state.vx())<.005?0:state.vx(),vy=Math.abs(state.vy())<.005?0:state.vy(),vz=Math.abs(state.vz())<.005?0:state.vz();
        double ix=input.x(),iz=input.z(),n=Math.hypot(ix,iz);
        if(n>1){ix/=n;iz/=n;}
        if(input.sneak()){ix*=.3;iz*=.3;}
        if(water&&s instanceof Ground g){Pose flow=waterFlow(g,floor(p.x()),floor(p.y()+.001),floor(p.z()));vx+=flow.x()*.014;vy+=flow.y()*.014;vz+=flow.z()*.014;}
        if(water&&(input.jump()||input.vertical()>0))vy+=.04;
        else if(input.jump()&&state.grounded()){
            vy=(double).42f+.1*Math.max(0,profile.jumpBoost());
            if(input.sprint()&&n>EPS){vx+=ix/n*.2;vz+=iz/n*.2;}
        }
        double slip=s instanceof Ground ground?ground.slipperiness(floor(p.x()),floor(p.y()-1),floor(p.z())):.6;
        double friction=state.grounded()?(float)slip*.91f:.91f;
        friction=Math.max(.05,friction);
        double speed=Math.max(.01,Math.min(.6,profile.speed()))*(input.sprint()?1.3:1);
        double acceleration=state.grounded()?(float)speed*(.16277136f/(friction*friction*friction)):(input.sprint()?.026:.02);
        if(water){
            double strider=Math.min(3,Math.max(0,profile.depthStrider()))*(state.grounded()?1:.5)/3;
            friction=.8f+(.54600006f-.8f)*strider;
            acceleration=.02+(speed-.02)*strider;
        }
        vx+=ix*.98*acceleration;vz+=iz*.98*acceleration;
        if(climbing){vx=Math.max(-.15,Math.min(.15,vx));vz=Math.max(-.15,Math.min(.15,vz));vy=Math.max(-.15,vy);if(input.sneak()&&vy<0)vy=0;}
        boolean web=touches(s,b,WEB);
        double dx=web?vx*.25:vx,dz=web?vz*.25:vz;
        if(web)vy*=.05;
        if(input.sneak()&&state.grounded()){
            for(int i=0;i<32&&Math.abs(dx)>EPS&&!supported(s,b,dx,0);i++)dx=approachZero(dx);
            for(int i=0;i<32&&Math.abs(dz)>EPS&&!supported(s,b,0,dz);i++)dz=approachZero(dz);
            for(int i=0;i<32&&Math.abs(dx)>EPS&&Math.abs(dz)>EPS&&!supported(s,b,dx,dz);i++){dx=approachZero(dx);dz=approachZero(dz);}
        }
        Move m=ordinary(b,collect(s,expand(b,dx,vy,dz)),dx,vy,dz);
        if((state.grounded()||vy<0&&changed(vy,m.y))&&(changed(dx,m.x)||changed(dz,m.z))){
            List<Box> obstacles=collect(s,expand(b,dx,.6,dz));
            Move a=step(b,obstacles,dx,dz,true),c=step(b,obstacles,dx,dz,false);
            Move best=norm(a)>norm(c)?a:c;
            if(norm(best)>norm(m)+EPS)m=best;
        }
        Pose feet=new Pose((m.box.x()+m.box.X())*.5,m.box.y(),(m.box.z()+m.box.Z())*.5);
        boolean horizontal=changed(dx,m.x)||changed(dz,m.z);
        boolean ground=vy<0&&changed(vy,m.y);
        if(changed(dx,m.x))vx=0;if(changed(dz,m.z))vz=0;
        if(changed(vy,m.y)){
            byte landed=below(s,feet);
            vy=vy<0&&!input.sneak()&&landed==SLIME?-vy:vy<0&&!input.sneak()&&landed==BED?-vy*.66f:0;
        }
        if(web){vx=0;vy=0;vz=0;}
        if(material(s,feet)==LADDER&&horizontal)vy=.2;
        if(ground&&!input.sneak()&&below(s,feet)==SLIME&&Math.abs(vy)<.1){double factor=.4+Math.abs(vy)*.2;vx*=factor;vz*=factor;}
        if(touches(s,m.box,SOUL_SAND)){vx*=.4;vz*=.4;}
        double nextY=water?vy*.8f-.02:profile.levitation()>0?(vy+(.05*profile.levitation()-vy)*.2)*.98f:(vy-.08)*.98f;
        return new State(feet,vx*friction,nextY,vz*friction,ground,horizontal);
    }
    /** Mineflayer-style bounded controller trials, additionally requiring a supported landing. */
    public static double steerPower(double distance,double momentum){
        return distance<.12?0:distance<.40&&momentum>.13?-.55:distance<.55?.55:1;
    }
    /** Closed-loop motion trial: preserve momentum, counter-steer to brake, and
     * only accept a landing on the intended support. No teleport or position snapping. */
    public static boolean reaches(Space space,Pose start,Pose target,boolean jump,boolean sprint,boolean drop){
        double delta=target.y()-start.y();
        Profile profile=space instanceof Ground g?g.profile():Profile.VANILLA;
        if(delta>1.26+Math.min(3,Math.max(0,profile.jumpBoost()))*.6||delta< -2.25)return false;
        return reachesFrom(space,new State(start,0,-.0784,0,true,false),target,jump,sprint,drop,false);
    }
    public static boolean reachesFrom(Space space,State initial,Pose target,boolean jump,boolean sprint,boolean drop,boolean immediate){
        Pose start=initial.feet();
        Profile profile=space instanceof Ground g?g.profile():Profile.VANILLA;
        double delta=target.y()-start.y();if(delta>1.26+Math.min(3,Math.max(0,profile.jumpBoost()))*.6||delta< -2.25)return false;
        for(int delay=0;delay<=(jump&&!immediate?3:0);delay++){
            State state=initial;
            boolean launched=false,air=false;
            for(int i=0;i<30;i++){
                double dx=target.x()-state.feet.x(),dz=target.z()-state.feet.z(),d=Math.hypot(dx,dz);
                if(i>0&&state.grounded()&&d<.30&&Math.abs(target.y()-state.feet.y())<.08&&(!jump||air)&&(!drop||air))return true;
                if(state.feet.y()<Math.min(start.y(),target.y())-.35)break;
                boolean takeoff=jump&&!launched&&i>=delay&&state.grounded();
                if(takeoff)launched=true;
                double directionX=d<EPS?0:dx/d,directionZ=d<EPS?0:dz/d;
                double momentum=state.vx()*directionX+state.vz()*directionZ;
                double power=steerPower(d,momentum);
                // Delay takeoff without walking off a narrow ledge.
                if(jump&&!launched)power=0;
                State next=tick(space,state,new Input(directionX*power,directionZ*power,takeoff,sprint,false));
                if(!next.grounded())air=true;
                if(next.horizontalCollision()&&Math.hypot(next.feet.x()-state.feet.x(),next.feet.z()-state.feet.z())<.001&&!takeoff&&i>8)break;
                state=next;
            }
        }
        return false;
    }
    /** Simulate a swim using legacy acceleration and drag, without teleporting between cells. */
    static boolean shallowLevel(int level){return level>=2&&level<=7;}
    private static boolean groundedShallow(Ground g,Pose p){
        if(!shallowLevel(g.fluidLevel(floor(p.x()),floor(p.y()+.001),floor(p.z())))
            ||g.fluidLevel(floor(p.x()),floor(p.y()+1.001),floor(p.z()))>=0)return false;
        double support=floorAt(g,p.x(),p.z(),p.y()-.025,p.y()+.005);
        return Double.isFinite(support)&&Math.abs(support-p.y())<=.025&&free(g,p);
    }
    static boolean wadesShallow(Ground g,Pose start,Pose target){
        if(Math.abs(start.y()-target.y())>.025||!groundedShallow(g,start)||!groundedShallow(g,target)
            ||!swept(g,start,target))return false;
        State state=new State(start,0,0,0,true,false);
        for(int i=0;i<48;i++){
            Pose current=state.feet();
            if(Math.abs(current.y()-start.y())>.06||!groundedShallow(g,current))return false;
            double dx=target.x()-current.x(),dz=target.z()-current.z(),d=Math.hypot(dx,dz);
            if(d<.32)return true;
            state=tick(g,state,new Input(dx/d,dz/d,false,false,false));
        }
        return false;
    }
    public static boolean swims(Space space,Pose start,Pose target){
        if(space instanceof Ground ground&&wadesShallow(ground,start,target))return true;
        State state=new State(start,0,0,0,false,false);
        for(int i=0;i<48;i++){
            double dx=target.x()-state.feet.x(),dz=target.z()-state.feet.z(),d=Math.hypot(dx,dz),dy=target.y()-state.feet.y();
            if(d<.32&&Math.abs(dy)<.35)return true;
            if(state.feet.y()<Math.min(start.y(),target.y())-1.25)return false;
            double power=steerPower(d,d< EPS?0:(state.vx()*dx+state.vz()*dz)/d);
            state=tick(space,state,new Input(d<EPS?0:dx/d*power,d<EPS?0:dz/d*power,dy>-.12,false,false,dy));
        }
        return false;
    }
}
