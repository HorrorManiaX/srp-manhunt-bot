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
 }
 static void check(boolean b){if(!b)throw new AssertionError();}
}
