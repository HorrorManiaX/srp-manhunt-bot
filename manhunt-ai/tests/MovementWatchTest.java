package com.x4yi.automata.manhunt;
public final class MovementWatchTest {
 public static void main(String[] args){
  var w=new SurvivorMovementWatch();
  for(int i=0;i<100;i++)check(!w.sample(false,0,0,0));
  for(int i=0;i<100;i++)check(!w.sample(true,0,i*.05,0));
  w.reset();check(!w.sample(true,0,0,0));
  for(int i=0;i<39;i++)check(!w.sample(true,0,0,0));
  check(w.sample(true,0,0,0));
  check(!SurvivorMovementWatch.stationary(true,false,false,false,false,200));
  check(!SurvivorMovementWatch.stationary(false,false,true,false,false,200));
  check(!SurvivorMovementWatch.stationary(false,false,false,false,true,200));
  check(SurvivorMovementWatch.stationary(false,false,false,false,false,120));
  check(!SurvivorMovementWatch.shouldRequest(false,true,100,10));
  check(!SurvivorMovementWatch.shouldRequest(true,false,100,10));
  check(SurvivorMovementWatch.shouldRequest(false,false,100,10));
  w.reset();
  check(!w.routeStalled(1,2,0,false));
  check(!w.routeStalled(1,2,79,false));
  check(w.routeStalled(1,2,80,false));
  check(!w.routeStalled(1,1.8,81,false));
  check(!w.routeStalled(2,2,200,false));
  check(!w.routeStalled(2,2,300,true));
  check(w.routeStalled(2,2,380,false));
 }
 static void check(boolean b){if(!b)throw new AssertionError();}
}
