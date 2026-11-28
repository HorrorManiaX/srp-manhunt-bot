/*
 * Adapted from Automatone / Baritone API pathing goals (LGPL-3.0-or-later).
 * Copyright the original Baritone contributors. Adapted to immutable server cells
 * and normalized movement costs, without client settings or render interfaces.
 */
package com.x4yi.automata.manhunt;
import java.util.List;
import static com.x4yi.automata.manhunt.SurvivorRouteSearch.Cell;
import static com.x4yi.automata.manhunt.SurvivorRouteSearch.horizontal;

public final class SurvivorGoals {
    private SurvivorGoals(){}
    public interface Goal {
        boolean isInGoal(Cell p);
        double heuristic(Cell p);
    }
    private static double dist(Cell p,Cell q){
        return Math.max(horizontal((double)p.x()-q.x(),(double)p.z()-q.z()),Math.abs((double)p.y()-q.y()));
    }
    public record Block(Cell position) implements Goal {
        public boolean isInGoal(Cell p){return position.equals(p);}
        public double heuristic(Cell p){return dist(p,position);}
    }
    public record XZ(int x,int z) implements Goal {
        public boolean isInGoal(Cell p){return p.x()==x&&p.z()==z;}
        public double heuristic(Cell p){return horizontal((double)p.x()-x,(double)p.z()-z);}
    }
    public record YLevel(int y) implements Goal {
        public boolean isInGoal(Cell p){return p.y()==y;}
        public double heuristic(Cell p){return Math.abs((double)p.y()-y);}
    }
    public record Near(Cell position,int radius) implements Goal {
        public Near{if(radius<0)throw new IllegalArgumentException("radius");}
        public boolean isInGoal(Cell p){
            double x=(double)p.x()-position.x(),y=(double)p.y()-position.y(),z=(double)p.z()-position.z();
            return x*x+y*y+z*z<=(double)radius*radius;
        }
        public double heuristic(Cell p){return Math.max(0,dist(p,position)-Math.sqrt(2)*radius);}
    }
    public record TwoBlocks(Cell position) implements Goal {
        public boolean isInGoal(Cell p){return p.x()==position.x()&&p.z()==position.z()&&(p.y()==position.y()||p.y()==position.y()-1);}
        public double heuristic(Cell p){return Math.min(dist(p,position),dist(p,new Cell(position.x(),position.y()-1,position.z())));}
    }
    public record GetToBlock(Cell position) implements Goal {
        public boolean isInGoal(Cell p){
            long y=(long)p.y()-position.y();
            return Math.abs((long)p.x()-position.x())+Math.abs(y<0?y+1:y)+Math.abs((long)p.z()-position.z())<=1;
        }
        public double heuristic(Cell p){return Math.max(0,new TwoBlocks(position).heuristic(p)-1);}
    }
    public record Composite(List<Goal> goals) implements Goal {
        public Composite{goals=List.copyOf(goals);if(goals.isEmpty())throw new IllegalArgumentException("empty goal");}
        public boolean isInGoal(Cell p){for(Goal g:goals)if(g.isInGoal(p))return true;return false;}
        public double heuristic(Cell p){double h=Double.POSITIVE_INFINITY;for(Goal g:goals)h=Math.min(h,g.heuristic(p));return h;}
    }
    public record Inverted(Goal original) implements Goal {
        public boolean isInGoal(Cell p){return !original.isInGoal(p);}
        public double heuristic(Cell p){return isInGoal(p)?0:1;}
    }
    public record Axis(int y) implements Goal {
        public boolean isInGoal(Cell p){return p.y()==y&&(p.x()==0||p.z()==0||Math.abs((long)p.x())==Math.abs((long)p.z()));}
        public double heuristic(Cell p){
            double x=Math.abs((double)p.x()),z=Math.abs((double)p.z());
            return Math.max(Math.min(Math.min(x,z),Math.abs(x-z)/Math.sqrt(2)),Math.abs((double)p.y()-y));
        }
    }
    public record RunAway(double distance,Integer maintainY,List<Cell> from) implements Goal {
        public RunAway{from=List.copyOf(from);if(from.isEmpty()||!Double.isFinite(distance)||distance<0)throw new IllegalArgumentException("retreat");}
        private double deficit(Cell p){
            double h=0;for(Cell f:from)h=Math.max(h,distance-Math.hypot((double)p.x()-f.x(),(double)p.z()-f.z()));return h;
        }
        public boolean isInGoal(Cell p){return (maintainY==null||p.y()==maintainY)&&deficit(p)<=0;}
        public double heuristic(Cell p){return Math.max(deficit(p),maintainY==null?0:Math.abs((double)p.y()-maintainY));}
    }
    /** Finite server variant of the original endless strict-direction tunneling goal. */
    public record StrictDirection(Cell origin,int dx,int dz,int distance) implements Goal {
        public StrictDirection{if(Math.abs(dx)+Math.abs(dz)!=1||distance<1||distance>256)throw new IllegalArgumentException("direction");}
        private Cell end(){return new Cell(origin.x()+dx*distance,origin.y(),origin.z()+dz*distance);}
        public boolean isInGoal(Cell p){return p.equals(end());}
        public double heuristic(Cell p){
            double side=Math.abs(((double)p.x()-origin.x())*dz)+Math.abs(((double)p.z()-origin.z())*dx);
            return dist(p,end())+side*5+Math.abs((double)p.y()-origin.y())*5;
        }
    }
}
