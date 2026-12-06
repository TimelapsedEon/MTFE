package com.timelapsedeon.mtfe.engine;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
class TerrainFieldBrokerTest {
    @AfterEach void stop(){TerrainFieldBroker.stop();TerrainFieldBroker.configure(false,false);}
    @Test void exactIdentityAndRawBits(){
        TerrainFieldBroker.setMode(TerrainFieldBroker.Mode.SHADOW);
        Object a=new Object(),b=new Object();
        try(var scope=TerrainFieldBroker.enter(TerrainFieldBroker.Consumer.CHUNK)){
            assertNull(TerrainFieldBroker.lookup(a,0,1,2));TerrainFieldBroker.observe(a,0,1,2,3);
            assertNull(TerrainFieldBroker.lookup(a,0,1,2));TerrainFieldBroker.observe(a,0,1,2,3);
            assertNull(TerrainFieldBroker.lookup(a,-0.0,1,2));TerrainFieldBroker.observe(a,-0.0,1,2,4);
            assertNull(TerrainFieldBroker.lookup(b,0,1,2));TerrainFieldBroker.observe(b,0,1,2,5);
            assertTrue(TerrainFieldBroker.report().stream().noneMatch(s->s.contains("failed=true")));
            TerrainFieldBroker.observe(a,0,1,2,99);
            assertTrue(TerrainFieldBroker.report().stream().anyMatch(s->s.contains("failed=true")));
        }
    }
    @Test void activeModeReturnsNativeValuesAfterCalibrationAndResets(){
        TerrainFieldBroker.setMode(TerrainFieldBroker.Mode.ON);Object a=new Object();
        try(var scope=TerrainFieldBroker.enter(TerrainFieldBroker.Consumer.CHUNK)){
            TerrainFieldBroker.observe(a,1,2,3,7);
            for(int i=0;i<256;i++){assertNull(TerrainFieldBroker.lookup(a,1,2,3));TerrainFieldBroker.observe(a,1,2,3,7);}
            assertEquals(7.0,TerrainFieldBroker.lookup(a,1,2,3));
            TerrainFieldBroker.setMode(TerrainFieldBroker.Mode.ON);
            assertNull(TerrainFieldBroker.lookup(a,1,2,3));
        }
    }
    @Test void scopesAndNamesAreRestricted(){
        TerrainFieldBroker.setMode(TerrainFieldBroker.Mode.ON);
        assertNull(TerrainFieldBroker.lookup(new Object(),0,0,0));
        assertNull(TerrainFieldBroker.workerHint("VoxySeedGen worker #0"));
        TerrainFieldBroker.configure(true,true);
        assertEquals(TerrainFieldBroker.Consumer.STREAMS,TerrainFieldBroker.workerHint("streamsreflowing-urgent"));
        assertEquals(TerrainFieldBroker.Consumer.SEEDGEN,TerrainFieldBroker.workerHint("VoxySeedGen worker #0"));
    }
}
