package com.x4yi.automata.manhunt;

/**
 * Server-independent continuous collision solver. Boxes are in block-local coordinates.
 * Sweep the player's actual volume against every collision component using slab
 * intersection, not samples of only the centre. Motion primitives approximate the
 * 1.12 player acceleration/gravity; the live executor still owns actual movement.
 */
public final class SurvivorContinuousPhysics {
    public record Box(double x,double y,double z,double X,double Y,double Z){}
    public record Pose(double x,double y,double z){}
    public interface Space { Box[] boxes(int x,int y,int z); }
    public static final Box[] EMPTY={};
    public static final Box[] FULL={new Box(0,0,0,1,1,1)};
    public static final double HALF=.30000001192092896, HEIGHT=1.8, STEP=.60;
    private static final double EPS=.00001;
    private SurvivorContinuousPhysics(){}
    private static int floor(double x){return (int)Math.floor(x);}
    private static boolean overlaps(double a,double A,double b,double B){return a<B-EPS&&A>b+EPS;}
    // Open interval intersection: touching a floor or wall is not penetration.
    private static boolean segment(double x,double y,double z,double dx,double dy,double dz,
                                   double a,double b,double c,double A,double B,double C){
        double lo=0,hi=1;
        if(Math.abs(dx)<EPS){if(x<=a||x>=A)return false;}
        else{double t=(a-x)/dx,u=(A-x)/dx;lo=Math.max(lo,Math.min(t,u));hi=Math.min(hi,Math.max(t,u));}
        if(hi<=lo+EPS)return false;
        if(Math.abs(dy)<EPS){if(y<=b||y>=B)return false;}
        else{double t=(b-y)/dy,u=(B-y)/dy;lo=Math.max(lo,Math.min(t,u));hi=Math.min(hi,Math.max(t,u));}
        if(hi<=lo+EPS)return false;
        if(Math.abs(dz)<EPS){if(z<=c||z>=C)return false;}
        else{double t=(c-z)/dz,u=(C-z)/dz;lo=Math.max(lo,Math.min(t,u));hi=Math.min(hi,Math.max(t,u));}
        return hi>lo+EPS;
    }
    public static boolean swept(Space s,Pose a,Pose b){
        return swept(s,a,b,HALF,HEIGHT);
    }
    private static boolean swept(Space s,Pose a,Pose b,double half,double height){
        double dx=b.x-a.x,dy=b.y-a.y,dz=b.z-a.z;
        int x0=floor(Math.min(a.x,b.x)-half),x1=floor(Math.max(a.x,b.x)+half);
        int y0=floor(Math.min(a.y,b.y))-1,y1=floor(Math.max(a.y,b.y)+height);
        int z0=floor(Math.min(a.z,b.z)-half),z1=floor(Math.max(a.z,b.z)+half);
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            for(Box q:s.boxes(x,y,z)){
                if(segment(a.x,a.y,a.z,dx,dy,dz,x+q.x-half+EPS,y+q.y-height+EPS,z+q.z-half+EPS,
                    x+q.X+half-EPS,y+q.Y-EPS,z+q.Z+half-EPS))return false;
            }
        }
        return true;
    }
    public static boolean ray(Space s,Pose a,Pose b){return swept(s,a,b,.0001,.0001);}
    public static boolean free(Space s,Pose p){return swept(s,p,p);}
    /** Highest real collision surface intersecting the footprint in the requested interval. */
    public static double floorAt(Space s,double x,double z,double min,double max){
        double top=Double.NEGATIVE_INFINITY;
        for(int y=floor(min)-2;y<=floor(max);y++)for(int xx=floor(x-HALF);xx<=floor(x+HALF);xx++)for(int zz=floor(z-HALF);zz<=floor(z+HALF);zz++)
            for(Box q:s.boxes(xx,y,zz)){
                double h=y+q.Y;
                if(h>=min-EPS&&h<=max+EPS&&h>top&&overlaps(x-HALF,x+HALF,xx+q.x,xx+q.X)&&overlaps(z-HALF,z+HALF,zz+q.z,zz+q.Z))top=h;
            }
        return top;
    }
    public static Pose stance(Space s,int x,int y,int z){
        double px=x+.5,pz=z+.5,h=floorAt(s,px,pz,y,y+.999);
        if(!Double.isFinite(h))return null;
        Pose p=new Pose(px,h,pz);
        return free(s,p)?p:null;
    }
    /** Continuous horizontal sweep with vanilla-sized step-up and downward support checks. */
    public static boolean walk(Space s,Pose from,Pose to){
        if(!free(s,from)||!free(s,to))return false;
        double dx=to.x-from.x,dz=to.z-from.z;
        int n=Math.max(1,(int)Math.ceil(Math.hypot(dx,dz)/.20));
        Pose prev=from;
        for(int i=1;i<=n;i++){
            double x=from.x+dx*i/n,z=from.z+dz*i/n;
            double y=floorAt(s,x,z,prev.y-STEP,prev.y+STEP);
            if(!Double.isFinite(y))return false;
            Pose next=new Pose(x,y,z);
            if(y>prev.y+EPS){
                Pose lifted=new Pose(prev.x,y,prev.z);
                if(!swept(s,prev,lifted)||!swept(s,lifted,next))return false;
            }else{
                Pose across=new Pose(x,prev.y,z);
                if(!swept(s,prev,across)||!swept(s,across,next))return false;
            }
            prev=next;
        }
        return Math.abs(prev.y-to.y)<.04;
    }
    /** 20 Hz ballistic jump with 0.42 initial vertical velocity and 0.08 gravity. */
    public static boolean jump(Space s,Pose from,Pose to,boolean sprint){
        if(!free(s,from)||!free(s,to)||to.y-from.y>1.26||from.y-to.y>2.25)return false;
        double dx=to.x-from.x,dz=to.z-from.z,d=Math.hypot(dx,dz);
        if(d<.01)return false;
        for(int delay=0;delay<=2;delay++){
            for(double speed:sprint?new double[]{.26,.29,.32}:new double[]{.16,.19,.22}){
                double moved=0,vy=.42;Pose prev=from;
                for(int tick=0;tick<22;tick++){
                    double horizontal=tick<delay?moved:Math.min(d,moved+speed);
                    double nx=from.x+dx*horizontal/d,nz=from.z+dz*horizontal/d;
                    double ny=prev.y+vy;
                    if(vy<=0&&ny<=to.y+EPS&&horizontal>=d-.015){
                        Pose across=new Pose(to.x,prev.y,to.z);
                        if(swept(s,prev,across)&&swept(s,across,to))return true;
                        break;
                    }
                    Pose raised=new Pose(prev.x,ny,prev.z),next=new Pose(nx,ny,nz);
                    if(!swept(s,prev,raised)||!swept(s,raised,next))break;
                    moved=horizontal;prev=next;vy=(vy-.08)*.98;
                    if(ny<to.y-.1&&vy<0)break;
                }
            }
        }
        return false;
    }
    /** Walk off a lip, then accelerate downward. Refuse excessive falls. */
    public static boolean drop(Space s,Pose from,Pose to){
        if(!free(s,from)||!free(s,to)||from.y-to.y<=STEP||from.y-to.y>2.25)return false;
        double dx=to.x-from.x,dz=to.z-from.z,d=Math.hypot(dx,dz);
        if(d<.01||d>1.5)return false;
        double moved=0,vy=0;Pose prev=from;
        for(int tick=0;tick<24;tick++){
            double nextDist=Math.min(d,moved+.20),nx=from.x+dx*nextDist/d,nz=from.z+dz*nextDist/d;
            Pose across=new Pose(nx,prev.y,nz);
            if(!swept(s,prev,across))return false;
            double support=floorAt(s,nx,nz,prev.y-.04,prev.y+.01);
            if(Double.isFinite(support)&&support>=prev.y-.04){vy=0;prev=across;moved=nextDist;continue;}
            vy=(vy-.08)*.98;double ny=prev.y+vy;
            if(ny<=to.y+EPS&&nextDist>=d-.015)return swept(s,across,to);
            Pose next=new Pose(nx,ny,nz);
            if(!swept(s,across,next))return false;
            prev=next;moved=nextDist;
        }
        return false;
    }
}
