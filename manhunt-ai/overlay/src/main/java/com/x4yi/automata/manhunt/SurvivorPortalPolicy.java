package com.x4yi.automata.manhunt;
import java.util.List;
import java.util.ArrayList;

/** Adapted from AltoClef ConstructNetherPortalObsidianTask and
 * LocateStrongholdCoordinatesTask (MIT, Copyright 2020 Adris Jautakas).
 * The full frame includes corner blocks so every placement has physical support.
 */
public final class SurvivorPortalPolicy {
    public record Offset(int x,int y,int z){}
    public record Ray(double x,double z,double dx,double dz){}
    public record Estimate(double x,double z){}
    private SurvivorPortalPolicy(){}
    public static List<Offset> frame(){
        ArrayList<Offset> r=new ArrayList<>();
        for(int z=-1;z<=2;z++)r.add(new Offset(0,-1,z));
        for(int y=0;y<=3;y++){r.add(new Offset(0,y,-1));r.add(new Offset(0,y,2));}
        r.add(new Offset(0,3,0));r.add(new Offset(0,3,1));return List.copyOf(r);
    }
    public static List<Offset> interior(){
        ArrayList<Offset> r=new ArrayList<>();
        for(int y=0;y<3;y++)for(int z=0;z<2;z++)r.add(new Offset(0,y,z));return List.copyOf(r);
    }
    public static Estimate intersect(Ray a,Ray b){
        double normA=Math.hypot(a.dx,a.dz),normB=Math.hypot(b.dx,b.dz);
        if(normA<.01||normB<.01||Math.hypot(a.x-b.x,a.z-b.z)<20)return null;
        double cross=a.dx*b.dz-a.dz*b.dx;
        if(Math.abs(cross)<.025*normA*normB)return null;
        double t=((b.x-a.x)*b.dz-(b.z-a.z)*b.dx)/cross;
        double u=((b.x-a.x)*a.dz-(b.z-a.z)*a.dx)/cross;
        if(t<0||u<0)return null;
        double x=a.x+t*a.dx,z=a.z+t*a.dz;
        if(!Double.isFinite(x)||!Double.isFinite(z)||Math.abs(x)>29900000||Math.abs(z)>29900000)return null;
        return new Estimate(x,z);
    }
}
