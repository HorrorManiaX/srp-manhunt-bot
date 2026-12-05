package com.x4yi.automata.manhunt;
import java.util.Arrays;
import java.io.IOException;
public final class SchematicPaletteSelfTest{
    static void invalid(byte[] b,int n)throws Exception{try{SurvivorSchematicPalette.decode(b,n);throw new AssertionError("invalid input accepted");}catch(IOException expected){}}
    public static void main(String[] args)throws Exception{
        if(!Arrays.equals(SurvivorSchematicPalette.decode(new byte[]{0,127,(byte)128,1,(byte)255,127},4),new int[]{0,127,128,16383}))throw new AssertionError("varint decode");
        invalid(new byte[]{(byte)128},1);invalid(new byte[]{0,0},1);invalid(new byte[]{(byte)255,(byte)255,(byte)255,(byte)255,8},1);invalid(new byte[]{0},8193);
        System.out.println("Sponge palette decoder and bounds passed");
    }
}