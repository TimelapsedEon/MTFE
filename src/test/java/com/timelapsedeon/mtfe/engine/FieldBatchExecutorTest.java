package com.timelapsedeon.mtfe.engine;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
class FieldBatchExecutorTest {
    @Test void lazinessAndProjectedDeduplication() {
        var count=new AtomicInteger();
        var source=new FieldPlan.Leaf("pure",FieldPlan.X,p->{count.incrementAndGet();return p.x();});
        var poison=new FieldPlan.Leaf("unused",7,p->{throw new AssertionError();});
        var root=new FieldPlan.Choice(source,-10,10,new FieldPlan.Binary(FieldPlan.BinaryOp.ADD,source,source),poison);
        var points=new ArrayList<FieldPlan.Point>();
        for(int x=-3;x<4;x++) for(int y=-20;y<20;y++) points.add(new FieldPlan.Point(x,y,9));
        var result=new FieldBatchExecutor(null,512).evaluate(List.of(root),points);
        assertEquals(7,count.get());
        for(int i=0;i<points.size();i++) assertEquals(2*points.get(i).x(),result.values()[0][i]);
    }
    @Test void signedZeroAndSplineMatchScalar() {
        var axis=new FieldPlan.Axis(FieldPlan.X);
        var s=new FieldPlan.Spline(axis,new float[]{-2,0,0,2},
            List.of(new FieldPlan.Constant(-0.0),new FieldPlan.Constant(1),new FieldPlan.Constant(2),new FieldPlan.Constant(8)),new float[]{0,1,0,-1});
        var roots=List.<FieldPlan.Node>of(s,new FieldPlan.Binary(FieldPlan.BinaryOp.MULTIPLY,new FieldPlan.Constant(-0.0),s));
        var points=new ArrayList<FieldPlan.Point>();
        for(int x=-10;x<=10;x++) points.add(new FieldPlan.Point(x,0,0));
        var a=FieldPlan.evaluate(roots,points);var b=new FieldBatchExecutor(null,512).evaluate(roots,points);
        for(int i=0;i<roots.size();i++) for(int j=0;j<points.size();j++)
            assertEquals(Double.doubleToRawLongBits(a.values()[i][j]),Double.doubleToRawLongBits(b.values()[i][j]));
    }
}
