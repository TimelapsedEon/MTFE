package com.timelapsedeon.mtfe.engine;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RegionalLatticeTest {
    @Test void fourByFourSharesAllBoundariesAndPreservesAbsoluteCoordinates() {
        List<RegionalLattice.Chunk> chunks=new ArrayList<>();
        for(int x=-2;x<2;x++) for(int z=-2;z<2;z++) chunks.add(new RegionalLattice.Chunk(x,z));
        var grid=new RegionalLattice(chunks,4,-64,384,8);
        assertEquals(19600,grid.independentPoints());
        assertEquals(14161,grid.pointCount());
        var a=new RegionalLattice.Chunk(-1,-1);
        var b=new RegionalLattice.Chunk(0,-1);
        for(int z=0;z<5;z++) for(int y=0;y<49;y++)
            assertEquals(grid.index(a,4,y,z),grid.index(b,0,y,z));
        assertEquals(new FieldPlan.Point(0,-64,-16),grid.point(grid.index(b,0,0,0)));
        assertEquals(new FieldPlan.Point(16,320,0),grid.point(grid.index(b,4,48,4)));
        var node=new FieldPlan.Leaf("test",FieldPlan.XYZ,p->p.x()*10000.0+p.y()*100.0+p.z());
        var result=grid.evaluate(List.of(node));
        for(int i=0;i<grid.pointCount();i++) {
            var p=grid.point(i);
            assertEquals(node.sampler().sample(p),result.fields()[0][i]);
        }
        assertEquals(grid.pointCount(),result.stats().nativeLeafCalls());
    }
    @Test void sparseDuplicateRequestsAndBounds() {
        var a=new RegionalLattice.Chunk(-10,7);
        var b=new RegionalLattice.Chunk(10,7);
        var grid=new RegionalLattice(List.of(a,b,a),4,-64,384,8);
        assertEquals(2,grid.chunks().size());
        assertEquals(2450,grid.pointCount());
        assertThrows(IllegalArgumentException.class,()->new RegionalLattice(List.of(a),3,-64,384,8));
        assertThrows(IllegalArgumentException.class,()->new RegionalLattice(List.of(a),1,-64,1048576,1));
        assertThrows(ArithmeticException.class,()->new RegionalLattice(List.of(new RegionalLattice.Chunk(Integer.MAX_VALUE,0)),4,-64,384,8));
        assertThrows(IllegalArgumentException.class,()->grid.index(new RegionalLattice.Chunk(0,0),0,0,0));
    }
}
