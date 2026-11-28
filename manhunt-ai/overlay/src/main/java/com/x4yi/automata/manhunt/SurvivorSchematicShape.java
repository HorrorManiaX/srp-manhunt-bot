/*
 * Adapted from Baritone / Automatone FillSchematic, ShellSchematic and WallsSchematic.
 * LGPL-3.0-or-later; original Baritone contributors.
 * Additive masks for bounded server building; unlike original FillSchematic,
 * mismatched existing blocks are preserved.
 */
package com.x4yi.automata.manhunt;
import java.util.*;
public final class SurvivorSchematicShape {
    public enum Mode { FILL, SHELL, WALLS }
    public record Offset(int x,int y,int z){}
    private SurvivorSchematicShape(){}
    public static List<Offset> cells(Mode mode,int w,int h,int l){
        if(w<1||h<1||l<1||w>32||h>32||l>32||(long)w*h*l>8192)throw new IllegalArgumentException("invalid shape dimensions");
        List<Offset> result=new ArrayList<>();
        for(int y=0;y<h;y++)for(int z=0;z<l;z++)for(int x=0;x<w;x++){
            boolean wall=x==0||x==w-1||z==0||z==l-1;
            if(mode==Mode.FILL||wall||mode==Mode.SHELL&&(y==0||y==h-1))result.add(new Offset(x,y,z));
        }
        return List.copyOf(result);
    }
}
