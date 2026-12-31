package com.example.stm32camera;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
final class WifiCodec {
    static byte[] header(int type,int mode,int len,int seq){
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .put((byte)'W').put((byte)'8').put((byte)'N').put((byte)'1')
            .put((byte)type).put((byte)mode).putShort((short)0).putInt(len).putInt(seq).array();
    }
    static int ack(byte[] a,int seq){
        if(a.length!=12||a[0]!='W'||a[1]!='8'||a[2]!='N'||a[3]!='A'||
                ByteBuffer.wrap(a,4,4).order(ByteOrder.LITTLE_ENDIAN).getInt()!=seq)return -1;
        return a[8]&255;
    }
}
