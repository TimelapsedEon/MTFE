// MTFE's FP64 normal-noise batch backend. No relaxed math or fused contraction.
#pragma OPENCL EXTENSION cl_khr_fp64 : enable
#pragma OPENCL FP_CONTRACT OFF

__constant int gradients[48] = {
 1,1,0, -1,1,0, 1,-1,0, -1,-1,0,
 1,0,1, -1,0,1, 1,0,-1, -1,0,-1,
 0,1,1, 0,-1,1, 0,1,-1, 0,-1,-1,
 1,1,0, 0,-1,1, -1,1,0, 0,-1,-1
};
typedef struct { int cell; double fraction; double fade; } Axis;
static Axis prepare(double v,double frequency,double origin) {
    double scaled=v*frequency;
    double wrapped=scaled-convert_double(convert_long_rtz(floor(scaled/33554432.0+0.5)))*33554432.0;
    double shifted=wrapped+origin;
    Axis a;
    a.cell=convert_int_rtz(floor(shifted));
    double u=shifted-convert_double(a.cell);
    a.fraction=u;
    a.fade=u*u*u*(u*(u*6.0-15.0)+10.0);
    return a;
}
static int perm(__global const uchar *p,int i) { return (int)p[i&255]; }
static double corner(__global const uchar *p,Axis x,Axis y,Axis z,int dx,int dy,int dz) {
    int h=perm(p,perm(p,perm(p,x.cell+dx)+y.cell+dy)+z.cell+dz)&15;
    double px=dx?x.fraction-1.0:x.fraction;
    double py=dy?y.fraction-1.0:y.fraction;
    double pz=dz?z.fraction-1.0:z.fraction;
    return gradients[h*3]*px+gradients[h*3+1]*py+gradients[h*3+2]*pz;
}
static double mix_exact(double t,double a,double b) { return a+t*(b-a); }
static double edge(__global const uchar *p,Axis x,Axis y,Axis z,int dy,int dz) {
    return mix_exact(x.fade,corner(p,x,y,z,0,dy,dz),corner(p,x,y,z,1,dy,dz));
}
static double plane(__global const uchar *p,Axis x,Axis y,Axis z,int dz) {
    return mix_exact(y.fade,edge(p,x,y,z,0,dz),edge(p,x,y,z,1,dz));
}
static double stack(__global const uchar *permutations,__global const double *parameters,
                    int start,int end,double x,double y,double z) {
    double result=0.0;
    for(int i=start;i<end;i++) {
        __global const double *v=parameters+i*6;
        __global const uchar *p=permutations+i*256;
        Axis a=prepare(x,v[3],v[0]),b=prepare(y,v[3],v[1]),c=prepare(z,v[3],v[2]);
        double value=mix_exact(c.fade,plane(p,a,b,c,0),plane(p,a,b,c,1));
        result+=v[4]*value*v[5];
    }
    return result;
}
__kernel void normal_batch(__global const double *xyz,__global const uchar *permutations,
                    __global const double *parameters,int firstCount,int totalCount,
                    double secondScale,double factor,__global double *output) {
    size_t i=get_global_id(0);
    double x=xyz[3*i],y=xyz[3*i+1],z=xyz[3*i+2];
    double a=stack(permutations,parameters,0,firstCount,x,y,z);
    double b=stack(permutations,parameters,firstCount,totalCount,x*secondScale,y*secondScale,z*secondScale);
    output[i]=(a+b)*factor;
}
