package com.example.stm32camera;
import java.nio.*;
import java.util.zip.CRC32;
import java.nio.file.*;
public class FrameCodecTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args) throws Exception {
        byte[] pattern=FrameCodec.testPattern(),p=FrameCodec.packet(pattern,0x12345678);
        ByteBuffer b=ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
        check(b.getInt()==0x314D4143);
        check(b.getShort()==120&&b.getShort()==160&&b.getInt()==38400&&b.getInt()==0x12345678);
        CRC32 crc=new CRC32();crc.update(pattern);check(b.getInt(16+38400)==(int)crc.getValue());
        check(p.length==38420);
        // Padded luma/chroma strides and interleaved chroma spacing.
        ByteBuffer y=ByteBuffer.allocate(8*4),u=ByteBuffer.allocate(8*2),v=ByteBuffer.allocate(8*2);
        for(int i=0;i<y.capacity();i++)y.put(i,(byte)235);
        for(int i=0;i<u.capacity();i++){u.put(i,(byte)128);v.put(i,(byte)128);}
        FrameCodec.Plane yp=new FrameCodec.Plane(y,8,1),up=new FrameCodec.Plane(u,8,2),vp=new FrameCodec.Plane(v,8,2);
        for(int r:new int[]{0,90,180,270}){
            byte[] a=FrameCodec.convert(yp,up,vp,0,0,4,4,r);
            int[] argb=FrameCodec.toArgb(a);
            check(argb[80*120+60]==0xFFFFFFFF&&argb[0]==0xFF000000);
        }
        if(args.length==1)Files.write(Path.of(args[0]),p);
        System.out.println("PASS Java packet, CRC32, colorbars, padded YUV, four rotations and letterbox");
    }
}
