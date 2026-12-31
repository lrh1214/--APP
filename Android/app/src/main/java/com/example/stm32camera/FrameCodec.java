package com.example.stm32camera;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;

final class FrameCodec {
    static final int W=120, H=160, BYTES=W*H*2;
    static byte[] packet(byte[] rgb,int seq) {
        if(rgb.length!=BYTES) throw new IllegalArgumentException("frame size");
        CRC32 crc=new CRC32();
        crc.update(rgb);
        return ByteBuffer.allocate(16+BYTES+4).order(ByteOrder.LITTLE_ENDIAN)
            .put((byte)'C').put((byte)'A').put((byte)'M').put((byte)'1')
            .putShort((short)W).putShort((short)H).putInt(BYTES).putInt(seq)
            .put(rgb).putInt((int)crc.getValue()).array();
    }
    static int rgb565(int r,int g,int b){return ((r&248)<<8)|((g&252)<<3)|(b>>3);}
    static void put(byte[] a,int i,int v){a[i]=(byte)v;a[i+1]=(byte)(v>>>8);}
    static byte[] testPattern(){return testPattern(W,H);}
    static byte[] testPattern(int width,int height){
        int[] colors={0xF800,0x07E0,0x001F,0xFFFF,0x0000,0xFFE0};
        byte[] a=new byte[width*height*2];
        for(int y=0;y<height;y++)for(int x=0;x<width;x++){
            int c=colors[x*colors.length/width];
            if(y<5)c=0xF81F; else if(y>=height-5)c=0x07FF;
            if(x<3)c=0xFFFF;else if(x>=width-3)c=0;
            put(a,2*(y*width+x),c);
        }
        return a;
    }
    static int[] toArgb(byte[] a){
        int[] pixels=new int[a.length/2];
        for(int i=0;i<pixels.length;i++){
            int p=(a[2*i]&255)|((a[2*i+1]&255)<<8);
            int r=(p>>11)&31,g=(p>>5)&63,b=p&31;
            pixels[i]=0xFF000000|((r*255/31)<<16)|((g*255/63)<<8)|(b*255/31);
        }
        return pixels;
    }
    static int clamp(int v){return Math.max(0,Math.min(255,v));}
    static final class Plane {
        final ByteBuffer b; final int base,row,pixel;
        Plane(ByteBuffer b,int row,int pixel){this.b=b;this.base=b.position();this.row=row;this.pixel=pixel;}
        int get(int x,int y){return b.get(base+y*row+x*pixel)&255;}
    }
    /* Preserve the complete camera crop rectangle, letterboxing when needed.
       rotation specifies clockwise rotation of sensor pixels into portrait. */
    static byte[] convert(Plane yp,Plane up,Plane vp,int left,int top,int sw,int sh,int rotation){
        return convert(yp,up,vp,left,top,sw,sh,rotation,W,H);
    }
    static byte[] convert(Plane yp,Plane up,Plane vp,int left,int top,int sw,int sh,int rotation,int width,int height){
        if(rotation!=0&&rotation!=90&&rotation!=180&&rotation!=270)rotation=90;
        int rw=(rotation==90||rotation==270)?sh:sw;
        int rh=(rotation==90||rotation==270)?sw:sh;
        float scale=Math.min(width/(float)rw,height/(float)rh);
        int dw=Math.max(1,Math.min(width,Math.round(rw*scale)));
        int dh=Math.max(1,Math.min(height,Math.round(rh*scale)));
        int ox=(width-dw)/2,oy=(height-dh)/2;
        byte[] result=new byte[width*height*2];
        for(int y=0;y<dh;y++)for(int x=0;x<dw;x++){
            int rx=x*rw/dw,ry=y*rh/dh,sx,sy;
            switch(rotation){
                case 90: sx=ry;sy=sh-1-rx;break;
                case 180:sx=sw-1-rx;sy=sh-1-ry;break;
                case 270:sx=sw-1-ry;sy=rx;break;
                default:sx=rx;sy=ry;break;
            }
            sx+=left;sy+=top;
            int yy=Math.max(0,yp.get(sx,sy)-16);
            int u=up.get(sx/2,sy/2)-128,v=vp.get(sx/2,sy/2)-128;
            // BT.601 limited-range integer YUV conversion.
            int r=clamp((298*yy+409*v+128)>>8);
            int g=clamp((298*yy-100*u-208*v+128)>>8);
            int b=clamp((298*yy+516*u+128)>>8);
            put(result,2*((y+oy)*width+x+ox),rgb565(r,g,b));
        }
        return result;
    }
}
