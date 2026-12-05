package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorSchematicShape.*;
public final class SchematicShapeSelfTest{
    public static void main(String[] args){
        if(cells(Mode.FILL,5,4,5).size()!=100)throw new AssertionError("fill");
        if(cells(Mode.WALLS,5,4,5).size()!=64)throw new AssertionError("walls");
        if(cells(Mode.SHELL,5,4,5).size()!=82)throw new AssertionError("shell");
        if(cells(Mode.SHELL,1,4,1).size()!=4)throw new AssertionError("thin shell");
        try{cells(Mode.FILL,32,32,32);throw new AssertionError("bound");}catch(IllegalArgumentException expected){}
        System.out.println("Schematic fill/wall/shell masks passed");
    }
}