package com.x4yi.automata.manhunt;

import java.util.ArrayList;
import java.util.List;
import static com.x4yi.automata.manhunt.SurvivorContinuousPhysics.*;

/**
 * Legacy land-motion adaptation of PrismarineJS/prismarine-physics, MIT.
 * Reference: index.js, commit 1667e81126f6bc372510b8a60d429948c7cdfe4e,
 * moveEntity, moveEntityWithHeading and jump handling.
 * The world is an immutable server snapshot, not a Node.js process.
 * See META-INF/manhunt-ai/PrismarinePhysics-LICENSE.txt.
 */
public final class SurvivorTickPhysics {
    public record State(Pose feet,double vx,double vy,double vz,boolean grounded,boolean horizontalCollision){}
    public record Input(double x,double z,boolean jump,boolean sprint,boolean sneak){}
    public interface Ground extends Space {
        default double slipperiness(int x,int y,int z){return .6;}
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
    public static State tick(Space s,State state,Input input){
        Pose p=state.feet();Box b=body(p);
        double vx=Math.abs(state.vx())<.005?0:state.vx(),vy=Math.abs(state.vy())<.005?0:state.vy(),vz=Math.abs(state.vz())<.005?0:state.vz();
        double ix=input.x(),iz=input.z(),n=Math.hypot(ix,iz);
        if(n>1){ix/=n;iz/=n;}
        if(input.sneak()){ix*=.3;iz*=.3;}
        if(input.jump()&&state.grounded()){
            vy=(double).42f;
            if(input.sprint()&&n>EPS){vx+=ix/n*.2;vz+=iz/n*.2;}
        }
        double slip=s instanceof Ground ground?ground.slipperiness((int)Math.floor(p.x()),(int)Math.floor(p.y()-.01),(int)Math.floor(p.z())):.6;
        double friction=state.grounded()?slip*.91:.91;
        double acceleration=state.grounded()?(input.sprint()?.13:.1)*(.1627714/(friction*friction*friction)):(input.sprint()?.026:.02);
        vx+=ix*.98*acceleration;vz+=iz*.98*acceleration;
        double dx=vx,dz=vz;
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
        boolean ground=vy<0&&changed(vy,m.y);
        if(changed(dx,m.x))vx=0;if(changed(vy,m.y))vy=0;if(changed(dz,m.z))vz=0;
        return new State(feet,vx*friction,(vy-.08)*(double).98f,vz*friction,ground,changed(dx,m.x)||changed(dz,m.z));
    }
    /** Closed-loop motion trial: preserve momentum, counter-steer to brake, and
     * only accept a landing on the intended support. No teleport or position snapping. */
    public static boolean reaches(Space space,Pose start,Pose target,boolean jump,boolean sprint,boolean drop){
        double delta=target.y()-start.y();
        if(delta>1.26||delta< -2.25)return false;
        for(int delay=0;delay<=(jump?3:0);delay++){
            State state=new State(start,0,-.0784,0,true,false);
            boolean launched=false,air=false;
            for(int i=0;i<30;i++){
                double dx=target.x()-state.feet.x(),dz=target.z()-state.feet.z(),d=Math.hypot(dx,dz);
                if(i>0&&state.grounded()&&d<.30&&Math.abs(target.y()-state.feet.y())<.08&&(!jump||air))return true;
                if(state.feet.y()<Math.min(start.y(),target.y())-.35)break;
                boolean takeoff=jump&&!launched&&i>=delay&&state.grounded();
                if(takeoff)launched=true;
                double directionX=d<EPS?0:dx/d,directionZ=d<EPS?0:dz/d;
                double momentum=state.vx()*directionX+state.vz()*directionZ;
                double power=d<.12?0:d<.40&&momentum>.13?-.55:d<.55?.55:1;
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
}
