package com.example.stm32camera;

import android.hardware.usb.*;
import android.os.SystemClock;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class UsbLink implements CameraLink {
    static final int VID=0xCAFE, PID=0xF103;
    private UsbDeviceConnection conn;
    private UsbInterface intf;
    private UsbEndpoint out,in;
    private int seq=(int)SystemClock.elapsedRealtime();
    static boolean matches(UsbDevice d){return d!=null&&d.getVendorId()==VID&&d.getProductId()==PID;}
    void open(UsbManager manager,UsbDevice d) throws IOException {
        close();
        UsbDeviceConnection c=manager.openDevice(d);
        if(c==null)throw new IOException("USB 打开失败");
        for(int i=0;i<d.getInterfaceCount();i++){
            UsbInterface f=d.getInterface(i);
            if(f.getInterfaceClass()!=UsbConstants.USB_CLASS_VENDOR_SPEC)continue;
            UsbEndpoint eo=null,ei=null;
            for(int j=0;j<f.getEndpointCount();j++){
                UsbEndpoint ep=f.getEndpoint(j);
                if(ep.getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK)continue;
                if(ep.getDirection()==UsbConstants.USB_DIR_OUT)eo=ep;else ei=ep;
            }
            if(eo!=null&&ei!=null&&c.claimInterface(f,true)){
                conn=c;intf=f;out=eo;in=ei;return;
            }
        }
        c.close();throw new IOException("找不到相匹配的 Bulk 接口");
    }
    public void start() throws IOException {
        if(conn==null)throw new IOException("请先连接 USB");
        if(conn.controlTransfer(0x40,0x41,0,0,null,0,1000)!=0)
            throw new IOException("开发板未接受 START");
        byte[] stale=new byte[8];
        for(int i=0;i<3;i++)if(conn.bulkTransfer(in,stale,stale.length,60)<=0)break;
    }
    public void stop(){
        if(conn!=null)conn.controlTransfer(0x40,0x42,0,0,null,0,300);
    }
    public void send(byte[] rgb) throws IOException {
        if(conn==null)throw new IOException("USB 已断开");
        int current=++seq;
        byte[] packet=FrameCodec.packet(rgb,current);
        for(int pos=0;pos<packet.length;){
            int n=conn.bulkTransfer(out,packet,pos,Math.min(4096,packet.length-pos),1500);
            if(n<=0)throw new IOException("USB 写入超时");
            pos+=n;
        }
        long end=SystemClock.elapsedRealtime()+2500;
        byte[] reply=new byte[8];
        while(SystemClock.elapsedRealtime()<end){
            int n=conn.bulkTransfer(in,reply,reply.length,(int)Math.max(1,end-SystemClock.elapsedRealtime()));
            if(n!=8)throw new IOException("开发板 ACK 超时或长度错误");
            if(reply[0]!='A'||reply[1]!='C'||reply[2]!='K')throw new IOException("无效 ACK");
            int id=ByteBuffer.wrap(reply,4,4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if(id!=current)continue;
            if(reply[3]!=0)throw new IOException("开发板 CRC32 校验失败");
            return;
        }
        throw new IOException("ACK 序号不匹配");
    }
    public void close(){
        if(conn!=null){
            if(intf!=null)conn.releaseInterface(intf);
            conn.close();
        }
        conn=null;intf=null;out=null;in=null;
    }
}
