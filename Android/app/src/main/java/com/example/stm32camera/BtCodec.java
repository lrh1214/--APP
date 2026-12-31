package com.example.stm32camera;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;
import java.io.ByteArrayOutputStream;
final class BtCodec {
    static byte[] reduce(byte[] rgb,int w,int h){
        byte[] out=new byte[w*h];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            int p=2*((y*FrameCodec.H/h)*FrameCodec.W+x*FrameCodec.W/w);
            int c=(rgb[p]&255)|((rgb[p+1]&255)<<8);
            out[y*w+x]=(byte)(((c>>8)&0xe0)|((c>>6)&0x1c)|((c>>3)&3));
        }
        return out;
    }
    static byte[] rle(byte[] a){
        ByteArrayOutputStream b=new ByteArrayOutputStream(a.length);
        for(int i=0;i<a.length;){
            int n=1;while(i+n<a.length&&n<255&&a[i+n]==a[i])n++;
            b.write(n);b.write(a[i]&255);i+=n;
        }
        return b.toByteArray();
    }
    static byte[] packet(int type,int w,int h,int seq,byte[] raw){
        byte[] c=rle(raw);int enc=0;
        if(c.length<raw.length){raw=c;enc=1;}
        CRC32 crc=new CRC32();crc.update(raw);
        return ByteBuffer.allocate(20+raw.length).order(ByteOrder.LITTLE_ENDIAN)
            .put((byte)'B').put((byte)'T').put((byte)'V').put((byte)'1')
            .put((byte)type).put((byte)w).put((byte)h).put((byte)enc)
            .putInt(raw.length).putInt(seq).put(raw).putInt((int)crc.getValue()).array();
    }
    static byte[] preview(byte[] rgb,int w,int h){
        byte[] a=reduce(rgb,w,h),out=new byte[FrameCodec.BYTES];
        for(int y=0;y<FrameCodec.H;y++)for(int x=0;x<FrameCodec.W;x++){
            int v=a[(y*h/FrameCodec.H)*w+x*w/FrameCodec.W]&255;
            int c=(((v>>5)*31/7)<<11)|((((v>>2)&7)*63/7)<<5)|((v&3)*31/3);
            FrameCodec.put(out,2*(y*FrameCodec.W+x),c);
        }
        return out;
    }
}
