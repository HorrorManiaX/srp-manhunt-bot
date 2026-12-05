package com.x4yi.automata.manhunt;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.math.AxisAlignedBB;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class VagrantWallDescentPlannerTest {
    private static AxisAlignedBB body(){
        double w=.6F/2,h=1.8F;
        return new AxisAlignedBB(.5-w,2-h,1-2*w,.5+w,2,1);
    }
    private static final class TestVolume implements VagrantCeilingSteering.Volume{
        boolean dry=true,loaded=true,withCeiling=true,withGap;
        public boolean loaded(AxisAlignedBB q){return loaded;}
        public boolean knownDry(AxisAlignedBB q){return loaded&&dry;}
        public List<AxisAlignedBB> collisions(AxisAlignedBB q){
            var walls=new ArrayList<AxisAlignedBB>();
            walls.add(new AxisAlignedBB(-5,-9,-4,5,-8,3));
            if(withCeiling)walls.add(new AxisAlignedBB(-5,2,-4,5,3,3));
            if(withGap){
                walls.add(new AxisAlignedBB(-5,-2,1,5,2,2));
                walls.add(new AxisAlignedBB(-5,-8,1,5,-6,2));
            }else walls.add(new AxisAlignedBB(-5,-8,1,5,2,2));
            return walls.stream().filter(b->b.intersects(q)).toList();
        }
    }

    @Test void onlyPlansWhenNativeWallContactCanBeReacquiredOverDrySupportedLanding(){
        var v=new TestVolume();
        var p=VagrantWallDescentPlanner.plan(v,body());
        assertNotNull(p);
        assertEquals(0,p.toward().x());
        assertEquals(1,p.toward().z());
        assertEquals(0.0,p.tangentOffset());
        assertEquals(-8.0,p.landingFeet());
        assertTrue(VagrantWallDescentPlanner.safeNextArc(v,body(),p.toward(),p.landingFeet()));
    }

    @Test void refusesUnloadedWetBrokenOrNotCeilingLockedRooms(){
        var v=new TestVolume();
        v.loaded=false;
        assertNull(VagrantWallDescentPlanner.plan(v,body()));
        v.loaded=true;v.dry=false;
        assertNull(VagrantWallDescentPlanner.plan(v,body()));
        v.dry=true;v.withGap=true;
        assertNull(VagrantWallDescentPlanner.plan(v,body()));
        v.withGap=false;v.withCeiling=false;
        assertNull(VagrantWallDescentPlanner.plan(v,body()));
    }
}
