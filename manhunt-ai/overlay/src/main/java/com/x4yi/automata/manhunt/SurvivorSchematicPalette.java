/*
 * Adapted from Baritone / Automatone SpongeSchematic and VarInt.
 * LGPL-3.0-or-later; original Baritone contributors.
 */
package com.x4yi.automata.manhunt;
import java.io.IOException;
public final class SurvivorSchematicPalette {
    private SurvivorSchematicPalette(){}
    public static int[] decode(byte[] bytes,int cells)throws IOException{
        if(cells<1||cells>8192||bytes.length>cells*5)throw new IOException("invalid block data size");
        int[] result=new int[cells];int offset=0;
        for(int i=0;i<cells;i++){
            int value=0;boolean finished=false;
            for(int shift=0;shift<=28;shift+=7){
                if(offset==bytes.length)throw new IOException("truncated palette index");
                int b=bytes[offset++]&255;
                if(shift==28&&(b&248)!=0)throw new IOException("palette index overflow");
                value|=(b&127)<<shift;
                if((b&128)==0){finished=true;break;}
            }
            if(!finished)throw new IOException("unterminated palette index");
            result[i]=value;
        }
        if(offset!=bytes.length)throw new IOException("trailing block data");
        return result;
    }
}
