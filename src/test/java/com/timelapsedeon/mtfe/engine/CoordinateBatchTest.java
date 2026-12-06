package com.timelapsedeon.mtfe.engine;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class CoordinateBatchTest {
    @Test void exactRawBitsAndOrder(){
        var c=CoordinateBatch.of(new double[]{0,1,2,-0.0,1,2,0,1,2,3,4,5,-0.0,1,2});
        assertEquals(3,c.uniqueCount());
        assertEquals(Double.doubleToRawLongBits(-0.0),Double.doubleToRawLongBits(c.unique()[3]));
        assertArrayEquals(new double[]{10,20,10,30,20},c.expand(new double[]{10,20,30}));
    }
    @Test void collisionsDoNotAlias(){
        double[] x=new double[4096*3];
        for(int i=0;i<4096;i++){x[i*3]=(i%1024)-512;x[i*3+1]=1;x[i*3+2]=2;}
        var c=CoordinateBatch.of(x);assertEquals(1024,c.uniqueCount());
        double[] values=new double[1024];for(int i=0;i<1024;i++)values[i]=i-512;
        var expanded=c.expand(values);
        for(int i=0;i<4096;i++)assertEquals(x[i*3],expanded[i]);
    }
}
