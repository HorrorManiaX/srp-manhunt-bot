/*
 * Server adaptation of Automatone ICustomGoalProcess and Baritone goal semantics.
 * LGPL-3.0-or-later; original Baritone contributors.
 */
package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorRouteSearch.Cell;
import static com.x4yi.automata.manhunt.SurvivorGoals.*;
import java.util.*;

final class SurvivorGoalOrder {
    record Spec(Goal predicate,Cell anchor){}
    private static int number(String s,int min,int max){int n=Integer.parseInt(s);if(n<min||n>max)throw new IllegalArgumentException("goal coordinate/range");return n;}
    private static int xz(String s){return number(s,-29999984,29999984);}
    private static int y(String s){return number(s,1,254);}
    private static Cell pos(String[] a,int i){return new Cell(xz(a[i]),y(a[i+1]),xz(a[i+2]));}
    private static void length(String[] a,int n){if(a.length!=n)throw new IllegalArgumentException("goal arguments");}
    private static double dist(Cell a,Cell b){return Math.hypot((double)a.x()-b.x(),(double)a.z()-b.z())+Math.abs((double)a.y()-b.y());}
    static Spec parse(String encoded,Cell start){
        if(encoded==null||encoded.length()>512)throw new IllegalArgumentException("goal too long");
        String[] a=encoded.trim().split(" +");
        return switch(a[0]){
            case "block","adjacent","two" -> {
                length(a,4);Cell p=pos(a,1);
                yield new Spec(a[0].equals("block")?new Block(p):a[0].equals("adjacent")?new GetToBlock(p):new TwoBlocks(p),p);
            }
            case "near" -> {length(a,5);Cell p=pos(a,1);yield new Spec(new Near(p,number(a[4],1,32)),p);}
            case "xz" -> {length(a,3);int x=xz(a[1]),z=xz(a[2]);yield new Spec(new XZ(x,z),new Cell(x,start.y(),z));}
            case "y" -> {length(a,2);int yy=y(a[1]);yield new Spec(new YLevel(yy),new Cell(start.x(),yy,start.z()));}
            case "away" -> {
                length(a,5);Cell p=pos(a,1);int d=number(a[4],1,32);
                double dx=(double)start.x()-p.x(),dz=(double)start.z()-p.z(),norm=Math.hypot(dx,dz);
                if(norm==0){dx=1;norm=1;}
                int x=Math.max(-29999984,Math.min(29999984,(int)Math.round(p.x()+dx/norm*(d+2))));
                int z=Math.max(-29999984,Math.min(29999984,(int)Math.round(p.z()+dz/norm*(d+2))));
                yield new Spec(new RunAway(d,null,List.of(p)),new Cell(x,start.y(),z));
            }
            case "direction" -> {
                length(a,4);int dx=number(a[1],-1,1),dz=number(a[2],-1,1),d=number(a[3],1,256);
                int x=start.x()+dx*d,z=start.z()+dz*d;
                if(Math.abs(x)>29999984||Math.abs(z)>29999984)throw new IllegalArgumentException("goal outside border");
                yield new Spec(new StrictDirection(start,dx,dz,d),new Cell(x,start.y(),z));
            }
            case "axis" -> {
                length(a,2);int yy=y(a[1]),x=start.x(),z=start.z(),m=(int)((Math.abs((long)x)+Math.abs((long)z))/2);
                Cell[] choices={new Cell(0,yy,z),new Cell(x,yy,0),new Cell(x<0?-m:m,yy,z<0?-m:m)};
                Cell nearest=Arrays.stream(choices).min(Comparator.comparingDouble(p->dist(start,p))).orElseThrow();
                yield new Spec(new Axis(yy),nearest);
            }
            case "any" -> {
                if(a.length<7||a.length>25||(a.length-1)%3!=0)throw new IllegalArgumentException("any needs 2..8 positions");
                List<Goal> goals=new ArrayList<>();Cell best=null;
                for(int i=1;i<a.length;i+=3){Cell p=pos(a,i);goals.add(new Block(p));if(best==null||dist(start,p)<dist(start,best))best=p;}
                yield new Spec(new Composite(goals),best);
            }
            default -> throw new IllegalArgumentException("unknown navigation goal");
        };
    }
}
