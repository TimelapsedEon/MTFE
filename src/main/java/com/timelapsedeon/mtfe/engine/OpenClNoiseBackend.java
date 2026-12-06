package com.timelapsedeon.mtfe.engine;

import com.sun.jna.*;
import com.sun.jna.ptr.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Optional, thread-confined OpenCL 1.2 FP64 batch executor.
 * Loaded only by explicit diagnostics. No device/driver means no backend.
 * JNA is already distributed with Minecraft. No additional native binaries.
 */
public final class OpenClNoiseBackend implements AutoCloseable {
    public static final int MAX_POINTS=262144;
    private static final int MAX_OCTAVES=64;
    private static final long GPU=4, CPU=2, READ_ONLY=4, WRITE_ONLY=2, COPY_HOST_PTR=32;
    public interface CL extends Library {
        int clGetPlatformIDs(int n,Pointer[] ids,IntByReference count);
        int clGetDeviceIDs(Pointer platform,long type,int n,Pointer[] devices,IntByReference count);
        int clGetDeviceInfo(Pointer device,int key,long size,Pointer value,LongByReference actual);
        Pointer clCreateContext(Pointer props,int n,Pointer[] devices,Pointer notify,Pointer user,IntByReference error);
        Pointer clCreateCommandQueue(Pointer context,Pointer device,long props,IntByReference error);
        Pointer clCreateProgramWithSource(Pointer context,int n,String[] source,Pointer lengths,IntByReference error);
        int clBuildProgram(Pointer program,int n,Pointer[] devices,String options,Pointer notify,Pointer user);
        int clGetProgramBuildInfo(Pointer program,Pointer device,int key,long size,Pointer value,LongByReference actual);
        Pointer clCreateKernel(Pointer program,String name,IntByReference error);
        Pointer clCreateBuffer(Pointer context,long flags,long size,Pointer host,IntByReference error);
        int clSetKernelArg(Pointer kernel,int index,long size,Pointer arg);
        int clEnqueueNDRangeKernel(Pointer queue,Pointer kernel,int dim,Pointer offset,Pointer global,Pointer local,
                                   int n,Pointer waits,Pointer event);
        int clEnqueueWriteBuffer(Pointer queue,Pointer buffer,int block,long offset,long size,Pointer src,int n,Pointer waits,Pointer event);
        int clEnqueueReadBuffer(Pointer queue,Pointer buffer,int block,long offset,long size,Pointer dst,
                                int n,Pointer waits,Pointer event);
        int clFinish(Pointer queue);
        int clReleaseMemObject(Pointer object);
        int clReleaseKernel(Pointer kernel);
        int clReleaseProgram(Pointer program);
        int clReleaseCommandQueue(Pointer queue);
        int clReleaseContext(Pointer context);
    }
    private final CL cl;
    private final Pointer device;
    private final String name;
    private Pointer context,queue,program,kernel;
    private boolean closed;
    private static final int MAX_STATES=128;
    private record DeviceState(Pointer perm,Pointer params,int first,int count,double scale,double factor) {}
    private final IdentityHashMap<SeededNoise.State,DeviceState> states=new IdentityHashMap<>();
    private Pointer coordinateBuffer,outputBuffer;
    private Memory coordinates,output,arg,global;
    private int capacity;
    private long allocations,uploads,reuses,dispatches;
    public record Counters(long allocations,long stateUploads,long stateReuses,long dispatches,int residentStates,int capacity) {}
    public Counters counters() {return new Counters(allocations,uploads,reuses,dispatches,states.size(),capacity);}
    private OpenClNoiseBackend(CL cl,Pointer device,String name) {
        this.cl=cl; this.device=device; this.name=name;
    }
    private static void check(int status,String operation) {
        if(status!=0) throw new IllegalStateException(operation+" OpenCL error "+status);
    }
    private static Pointer created(Pointer p,IntByReference error,String op) {
        check(error.getValue(),op);
        if(p==null) throw new IllegalStateException(op+" returned null");
        return p;
    }
    private static String info(CL cl,Pointer device,int key) {
        var size=new LongByReference();
        check(cl.clGetDeviceInfo(device,key,0,null,size),"device info size");
        if(size.getValue()<1 || size.getValue()>65536) throw new IllegalStateException("Invalid device info size");
        try(var mem=new Memory(size.getValue())) {
            check(cl.clGetDeviceInfo(device,key,size.getValue(),mem,null),"device info");
            return mem.getString(0);
        }
    }
    /** CPU devices are explicitly permitted only for software conformance testing. */
    public static Optional<OpenClNoiseBackend> open(boolean allowCpu) {
        if(Native.POINTER_SIZE!=8 || Native.SIZE_T_SIZE!=8) return Optional.empty();
        final CL cl;
        try { cl=Native.load("OpenCL",CL.class); }
        catch(LinkageError | RuntimeException unavailable) { return Optional.empty(); }
        var count=new IntByReference();
        if(cl.clGetPlatformIDs(0,null,count)!=0 || count.getValue()<1 || count.getValue()>64) return Optional.empty();
        Pointer[] platforms=new Pointer[count.getValue()];
        check(cl.clGetPlatformIDs(platforms.length,platforms,null),"platforms");
        for(long kind:allowCpu?new long[]{GPU,CPU}:new long[]{GPU}) for(Pointer platform:platforms) {
            count.setValue(0);
            if(cl.clGetDeviceIDs(platform,kind,0,null,count)!=0 || count.getValue()<1 || count.getValue()>64) continue;
            Pointer[] devices=new Pointer[count.getValue()];
            check(cl.clGetDeviceIDs(platform,kind,devices.length,devices,null),"devices");
            for(Pointer device:devices) {
                try(var config=new Memory(8)) {
                    // Require FP64, denormals, INF/NAN, round-to-nearest and little-endian buffers.
                    if(cl.clGetDeviceInfo(device,0x1032,8,config,null)!=0 || (config.getLong(0)&7)!=7) continue;
                    if(cl.clGetDeviceInfo(device,0x1026,4,config,null)!=0 || config.getInt(0)==0) continue;
                }
                var backend=new OpenClNoiseBackend(cl,device,info(cl,device,0x102B));
                try { backend.initialize(); return Optional.of(backend); }
                catch(RuntimeException | LinkageError e) { backend.close(); throw e; }
            }
        }
        return Optional.empty();
    }
    private void initialize() {
        var error=new IntByReference();
        Pointer[] devices={device};
        context=created(cl.clCreateContext(null,1,devices,null,null,error),error,"context");
        queue=created(cl.clCreateCommandQueue(context,device,0,error),error,"queue");
        String source;
        try(var stream=OpenClNoiseBackend.class.getResourceAsStream("/mtfe/normal_noise.cl")) {
            if(stream==null) throw new IllegalStateException("Missing OpenCL kernel");
            source=new String(stream.readAllBytes(),StandardCharsets.UTF_8);
        } catch(IOException e) { throw new UncheckedIOException(e); }
        program=created(cl.clCreateProgramWithSource(context,1,new String[]{source},null,error),error,"program");
        int status=cl.clBuildProgram(program,1,devices,"-cl-std=CL1.2",null,null);
        if(status!=0) {
            var size=new LongByReference();
            String log="";
            if(cl.clGetProgramBuildInfo(program,device,0x1183,0,null,size)==0 && size.getValue()>0 && size.getValue()<1048576) {
                try(var mem=new Memory(size.getValue())) {
                    if(cl.clGetProgramBuildInfo(program,device,0x1183,size.getValue(),mem,null)==0) log=mem.getString(0);
                }
            }
            throw new IllegalStateException("OpenCL kernel build "+status+": "+log);
        }
        kernel=created(cl.clCreateKernel(program,"normal_batch",error),error,"kernel");
        arg=new Memory(8);global=new Memory(8);
    }
    public String deviceName() { return name; }
    private static void finiteBound(double v,double bound) {
        if(!Double.isFinite(v) || Math.abs(v)>bound) throw new IllegalArgumentException("Outside bounded OpenCL numeric domain");
    }
    public double[] evaluate(SeededNoise.State state,double[] xyz) {
        if(closed) throw new IllegalStateException("Closed backend");
        if(xyz.length%3!=0 || xyz.length==0 || xyz.length/3>MAX_POINTS || state.octaves()>MAX_OCTAVES)
            throw new IllegalArgumentException("Invalid batch size");
        for(double v:xyz) finiteBound(v,1e9);
        int points=xyz.length/3;
        DeviceState seed=resident(state);
        ensureCapacity(points);
        coordinates.write(0,xyz,0,xyz.length);
        try {
            check(cl.clEnqueueWriteBuffer(queue,coordinateBuffer,1,0,xyz.length*8L,coordinates,0,null,null),"write coordinates");
            pointerArg(arg,0,coordinateBuffer);pointerArg(arg,1,seed.perm());pointerArg(arg,2,seed.params());
            arg.setInt(0,seed.first());check(cl.clSetKernelArg(kernel,3,4,arg),"arg first");
            arg.setInt(0,seed.count());check(cl.clSetKernelArg(kernel,4,4,arg),"arg count");
            arg.setDouble(0,seed.scale());check(cl.clSetKernelArg(kernel,5,8,arg),"arg scale");
            arg.setDouble(0,seed.factor());check(cl.clSetKernelArg(kernel,6,8,arg),"arg factor");
            pointerArg(arg,7,outputBuffer);global.setLong(0,points);
            check(cl.clEnqueueNDRangeKernel(queue,kernel,1,null,global,null,0,null,null),"dispatch");
            check(cl.clEnqueueReadBuffer(queue,outputBuffer,1,0,points*8L,output,0,null,null),"read result");
            dispatches++;
            return output.getDoubleArray(0,points);
        } catch(RuntimeException | LinkageError e) {
            cl.clFinish(queue);
            throw e;
        }
    }
    private void ensureCapacity(int points) {
        if(points<=capacity) return;
        int next=1;
        while(next<points) next*=2;
        Pointer cb=null,ob=null;Memory c=null,o=null;
        try {
            c=new Memory(next*24L);o=new Memory(next*8L);
            cb=allocate(READ_ONLY,c.size(),null);
            ob=allocate(WRITE_ONLY,o.size(),null);
        } catch(RuntimeException | LinkageError e) {
            release(cb);release(ob);if(c!=null)c.close();if(o!=null)o.close();throw e;
        }
        release(coordinateBuffer);release(outputBuffer);
        if(coordinates!=null)coordinates.close();if(output!=null)output.close();
        coordinateBuffer=cb;outputBuffer=ob;coordinates=c;output=o;capacity=next;
    }
    private DeviceState resident(SeededNoise.State state) {
        var previous=states.get(state);
        if(previous!=null){reuses++;return previous;}
        finiteBound(state.secondScale(),16);finiteBound(state.factor(),1e9);
        var octaves=new ArrayList<>(state.first());octaves.addAll(state.second());
        int count=octaves.size();
        byte[] perms=new byte[Math.max(1,count)*256];
        double[] params=new double[Math.max(1,count)*6];
        for(int i=0;i<count;i++){
            var o=octaves.get(i);System.arraycopy(o.permutation(),0,perms,i*256,256);
            double[] p={o.ox(),o.oy(),o.oz(),o.frequency(),o.amplitude(),o.persistence()};
            for(int j=0;j<6;j++){finiteBound(p[j],j<3?1024:j==3?1e6:1e9);params[i*6+j]=p[j];}
        }
        // Bound device state; clear only after previous synchronous calls have completed.
        if(states.size()>=MAX_STATES){for(var s:states.values()){release(s.perm());release(s.params());}states.clear();}
        Pointer perm=null,param=null;
        try(var pm=new Memory(perms.length);var dm=new Memory(params.length*8L)){
            pm.write(0,perms,0,perms.length);dm.write(0,params,0,params.length);
            perm=allocate(READ_ONLY|COPY_HOST_PTR,pm.size(),pm);
            param=allocate(READ_ONLY|COPY_HOST_PTR,dm.size(),dm);
            var seed=new DeviceState(perm,param,state.first().size(),count,state.secondScale(),state.factor());
            states.put(state,seed);uploads++;return seed;
        }catch(RuntimeException | LinkageError e){release(perm);release(param);throw e;}
    }
    private Pointer allocate(long flags,long bytes,Pointer host){
        var error=new IntByReference();var p=created(cl.clCreateBuffer(context,flags,bytes,host,error),error,"buffer");allocations++;return p;
    }
    private void release(Pointer p){if(p!=null)cl.clReleaseMemObject(p);}
    private void pointerArg(Memory arg,int index,Pointer value) {
        arg.setPointer(0,value); check(cl.clSetKernelArg(kernel,index,8,arg),"buffer arg "+index);
    }
    @Override public void close() {
        if(closed) return;
        closed=true;
        if(queue!=null) cl.clFinish(queue);
        for(var s:states.values()){release(s.perm());release(s.params());}states.clear();
        release(coordinateBuffer);release(outputBuffer);
        if(coordinates!=null)coordinates.close();if(output!=null)output.close();if(arg!=null)arg.close();if(global!=null)global.close();
        if(kernel!=null) cl.clReleaseKernel(kernel);
        if(program!=null) cl.clReleaseProgram(program);
        if(queue!=null) cl.clReleaseCommandQueue(queue);
        if(context!=null) cl.clReleaseContext(context);
    }
}
