package com.x4yi.automata.manhunt;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
public final class CityAtlasSelfTest{
 public static void main(String[] args)throws Exception{
  String data="0\t0\troad\ta\tNORTH\n16\t0\troad\tb\tNORTH\n32\t0\troad\tc\tNORTH\n32\t16\troad\td\tNORTH\n32\t32\tpark\tpark\tNORTH\n";
  var a=SurvivorCityAtlas.read(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
  var start=new SurvivorCityAtlas.Point(0,0);var end=new SurvivorCityAtlas.Point(32,16);
  if(a.roadCount()!=4||a.parks().size()!=1||a.route(start,end,Set.of()).size()!=4||!a.route(start,end,Set.of(new SurvivorCityAtlas.Point(16,0))).isEmpty())throw new AssertionError("atlas route");
  if(args.length>0){try(var in=new FileInputStream(args[0])){var real=SurvivorCityAtlas.read(in);if(real.roadCount()<1000||real.parks().size()<100||real.buildings().size()<300)throw new AssertionError("atlas data");System.out.println("City atlas: "+real.roadCount()+" roads, "+real.parks().size()+" parks, "+real.buildings().size()+" buildings");}}
 }
}
