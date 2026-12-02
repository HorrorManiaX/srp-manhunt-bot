package com.x4yi.automata.manhunt;
public final class RouteProgressSelfTest{
 public static void main(String[] args){
  SurvivorRouteProgress p=new SurvivorRouteProgress();
  if(p.partial(1,10,0)||p.partial(1,9,20)||p.partial(1,10,40)||p.partial(1,9,60)||p.partial(1,10,80))throw new AssertionError("premature");
  if(!p.partial(1,9,130))throw new AssertionError("oscillation not detected");
  if(p.partial(1,7,150)||p.partial(2,20,150))throw new AssertionError("real progress/new goal");
 }
}
