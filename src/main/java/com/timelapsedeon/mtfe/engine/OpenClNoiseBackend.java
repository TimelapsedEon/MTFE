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
        finiteBound(state.secondScale(),16); finiteBound(state.factor(),1e9);
        var octaves=new ArrayList<>(state.first()); octaves.addAll(state.second());
        int count=octaves.size(), points=xyz.length/3;
        byte[] perms=new byte[Math.max(1,count)*256];
        double[] params=new double[Math.max(1,count)*6];
        for(int i=0;i<count;i++) {
            var o=octaves.get(i);
            System.arraycopy(o.permutation(),0,perms,i*256,256);
            double[] p={o.ox(),o.oy(),o.oz(),o.frequency(),o.amplitude(),o.persistence()};
            for(int j=0;j<6;j++) {
                finiteBound(p[j],j<3?1024:j==3?1e6:1e9);
                params[i*6+j]=p[j];
            }
        }
        var error=new IntByReference();
        List<Pointer> buffers=new ArrayList<>(4);
        try(var coordinates=new Memory(xyz.length*8L);var permutation=new Memory(perms.length);
            var parameters=new Memory(params.length*8L);var output=new Memory(points*8L);
            var arg=new Memory(8);var global=new Memory(8)) {
            coordinates.write(0,xyz,0,xyz.length); permutation.write(0,perms,0,perms.length);
            parameters.write(0,params,0,params.length);
            Pointer coords=buffer(buffers,READ_ONLY|COPY_HOST_PTR,coordinates.size(),coordinates,error);
            Pointer perm=buffer(buffers,READ_ONLY|COPY_HOST_PTR,permutation.size(),permutation,error);
            Pointer param=buffer(buffers,READ_ONLY|COPY_HOST_PTR,parameters.size(),parameters,error);
            Pointer out=buffer(buffers,WRITE_ONLY,output.size(),null,error);
            pointerArg(arg,0,coords); pointerArg(arg,1,perm); pointerArg(arg,2,param);
            arg.setInt(0,state.first().size()); check(cl.clSetKernelArg(kernel,3,4,arg),"arg first");
            arg.setInt(0,count); check(cl.clSetKernelArg(kernel,4,4,arg),"arg count");
            arg.setDouble(0,state.secondScale()); check(cl.clSetKernelArg(kernel,5,8,arg),"arg scale");
            arg.setDouble(0,state.factor()); check(cl.clSetKernelArg(kernel,6,8,arg),"arg factor");
            pointerArg(arg,7,out); global.setLong(0,points);
            check(cl.clEnqueueNDRangeKernel(queue,kernel,1,null,global,null,0,null,null),"dispatch");
            check(cl.clEnqueueReadBuffer(queue,out,1,0,output.size(),output,0,null,null),"read result");
            return output.getDoubleArray(0,points);
        } finally {
            // On exceptional dispatch/read paths, let queued work finish before releasing buffers.
            cl.clFinish(queue);
            for(Pointer buffer:buffers) cl.clReleaseMemObject(buffer);
        }
    }
    private Pointer buffer(List<Pointer> allocated,long flags,long bytes,Pointer host,IntByReference error) {
        Pointer p=created(cl.clCreateBuffer(context,flags,bytes,host,error),error,"buffer");
        allocated.add(p); return p;
    }
    private void pointerArg(Memory arg,int index,Pointer value) {
        arg.setPointer(0,value); check(cl.clSetKernelArg(kernel,index,8,arg),"buffer arg "+index);
    }
    @Override public void close() {
        if(closed) return;
        closed=true;
        if(queue!=null) cl.clFinish(queue);
        if(kernel!=null) cl.clReleaseKernel(kernel);
        if(program!=null) cl.clReleaseProgram(program);
        if(queue!=null) cl.clReleaseCommandQueue(queue);
        if(context!=null) cl.clReleaseContext(context);
    }
}
