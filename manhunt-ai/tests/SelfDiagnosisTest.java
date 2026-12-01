package com.x4yi.automata.manhunt;
public final class SelfDiagnosisTest {
 static SurvivorSelfDiagnosis.Sample sample(long tick,int mined,int routes,int woodSeen,int denied,int unreachable,String search){
  return new SurvivorSelfDiagnosis.Sample(tick,new SurvivorSelfDiagnosis.Counters(mined,0,0,0,0,0),routes,0,0,woodSeen,denied,unreachable,0,0,false,"WOOD","RESOURCE",search,"connected",true,false);
 }
 public static void main(String[] args){
  var d=new SurvivorSelfDiagnosis();
  check(d.observe(sample(0,0,0,0,0,0,"survey"))==null);
  check(d.observe(sample(1000,0,0,0,0,0,"survey"))==null);
  check(d.observe(sample(2400,0,0,4,0,4,"survey")).code().equals("WOOD"));
  check(d.observe(sample(4800,0,6,6,0,6,"survey")).code().equals("ROUTE"));
  check(d.observe(sample(7200,3,7,10,0,6,"survey")).code().equals("PROGRESS"));
  check(d.observe(sample(9600,3,7,10,0,6,"tool cannot harvest")).code().equals("TOOL"));
 }
 static void check(boolean b){if(!b)throw new AssertionError();}
}
