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
  if(!Arrays.equals(SurvivorCityImport.rotate(16,0,1),new int[]{0,16}))throw new AssertionError("rotation");
  var root=java.nio.file.Files.createTempDirectory("city-atlas-test");
  java.nio.file.Files.writeString(root.resolve("MG-UrbanMaster.BO4"),"Branch(0,0,0,true,junction,EAST,100.0,0)\n");
  java.nio.file.Files.writeString(root.resolve("junction.BO4"),"Branch(16,0,0,true,street,NORTH,100.0,0)\n");
  java.nio.file.Files.writeString(root.resolve("street.BO4"),"Block(0,16,0,CONCRETE:7)\n".repeat(64));
  if(!SurvivorCityImport.expand(root).contains(new SurvivorCityAtlas.Point(-32,32)))throw new AssertionError("nested rotated road");
  if(args.length>0){try(var in=new FileInputStream(args[0])){var real=SurvivorCityAtlas.read(in);if(real.roadCount()<1000||real.parks().size()<100||real.buildings().size()<300)throw new AssertionError("atlas data");System.out.println("City atlas: "+real.roadCount()+" roads, "+real.parks().size()+" parks, "+real.buildings().size()+" buildings");}}
 }
}
