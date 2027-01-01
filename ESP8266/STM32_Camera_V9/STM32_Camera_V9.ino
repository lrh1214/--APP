/* NodeMCU ESP-12F, ESP8266 Arduino core 3.1.2.
 * D5=GPIO14 SCK, D6=GPIO12 MISO, D7=GPIO13 MOSI,
 * D1=GPIO5 CS/request (active low), D2=GPIO4 READY (input).
 * TCP W8N1 -> fixed W8S1 line-block SPI protocol. No whole frame buffering.
 */
#include <ESP8266WiFi.h>
#include <SPI.h>
static const char *SSID="STM32_CAMERA",*PASSWORD="STM32cam8";
static const uint8_t PIN_CS=5,PIN_READY=4;
#ifndef CAMERA_SPI_HZ
#define CAMERA_SPI_HZ 4000000UL
#endif
static const uint16_t PAYLOAD=1920,SIZE=1940;
static const uint8_t PING=1,DATA=2,STOP=3,NOP=4,AI=5;
static uint8_t tx[SIZE] __attribute__((aligned(4)));
static uint8_t rx[SIZE] __attribute__((aligned(4)));
WiFiServer server(5008);
static uint32_t get32(const uint8_t *p){return (uint32_t)p[0]|((uint32_t)p[1]<<8)|((uint32_t)p[2]<<16)|((uint32_t)p[3]<<24);}
static uint16_t get16(const uint8_t *p){return (uint16_t)(p[0]|((uint16_t)p[1]<<8));}
static void put32(uint8_t *p,uint32_t v){for(unsigned i=0;i<4;i++)p[i]=(uint8_t)(v>>(8*i));}
static void put16(uint8_t *p,uint16_t v){p[0]=(uint8_t)v;p[1]=(uint8_t)(v>>8);}
static uint32_t crc(const uint8_t *p,uint32_t n){
    static const uint32_t t[16]={0x00000000u,0x1db71064u,0x3b6e20c8u,0x26d930acu,0x76dc4190u,0x6b6b51f4u,0x4db26158u,0x5005713cu,0xedb88320u,0xf00f9344u,0xd6d6a3e8u,0xcb61b38cu,0x9b64c2b0u,0x86d3d2d4u,0xa00ae278u,0xbdbdf21cu};
    uint32_t c=0xffffffffu;
    while(n--){c^=*p++;c=(c>>4)^t[c&15];c=(c>>4)^t[c&15];}
    return c^0xffffffffu;
}
static bool waitReady(bool level,uint32_t timeout){
    uint32_t start=millis();
    while((digitalRead(PIN_READY)==HIGH)!=level){
        if(millis()-start>=timeout)return false;
        yield();
    }
    return true;
}
// Fill header after pixel bytes are read. Fixed payload, reserved bytes zero.
static void packet(uint8_t type,uint8_t mode,uint16_t y,uint32_t seq,uint16_t rows){
    tx[0]='W';tx[1]='8';tx[2]='S';tx[3]='1';tx[4]=type;tx[5]=mode;
    put16(tx+6,y);put32(tx+8,seq);put16(tx+12,rows);tx[14]=tx[15]=0;
    if(type!=DATA&&type!=AI)memset(tx+16,0,PAYLOAD);
    put32(tx+SIZE-4,crc(tx,SIZE-4));
}
static bool exchange(){
    if(!waitReady(false,1500))return false;
    SPI.beginTransaction(SPISettings(CAMERA_SPI_HZ,MSBFIRST,SPI_MODE0));
    digitalWrite(PIN_CS,LOW);
    if(!waitReady(true,1500)){
        digitalWrite(PIN_CS,HIGH);SPI.endTransaction();return false;
    }
    SPI.transferBytes(tx,rx,SIZE);
    digitalWrite(PIN_CS,HIGH);
    SPI.endTransaction();
    return waitReady(false,2000);
}
// ACK for transaction n is transmitted during transaction n+1.
static uint8_t checkAck(uint32_t seq,uint16_t y,uint8_t type){
    if(memcmp(rx,"W8AK",4)||get32(rx+4)!=seq||get16(rx+8)!=y||
       rx[10]!=type||get32(rx+12)!=crc(rx,12))return 5;
    return rx[11];
}
static uint8_t control(uint8_t type,uint32_t seq){
    packet(type,0,0,seq,0);if(!exchange())return 4;
    packet(NOP,0,0,seq,0);if(!exchange())return 4;
    return checkAck(seq,0,type);
}
static bool readExact(WiFiClient &c,uint8_t *p,uint32_t len,uint32_t timeout){
    uint32_t last=millis();
    while(len){
        int a=c.available();
        if(a>0){
            size_t n=(uint32_t)a<len?(uint32_t)a:len;
            int got=c.read(p,n);
            if(got>0){p+=got;len-=got;last=millis();continue;}
        }
        if(!c.connected()||millis()-last>timeout)return false;
        delay(1);
    }
    return true;
}
static uint8_t frame(WiFiClient &c,uint8_t mode,uint32_t seq){
    uint16_t h=mode?320:160,rows=mode?4:8;
    for(uint16_t y=0;y<h;y+=rows){
        if(!readExact(c,tx+16,PAYLOAD,5000))return 6;
        packet(DATA,mode,y,seq,rows);
        if(!exchange())return 4;
        if(y){uint8_t st=checkAck(seq,y-rows,DATA);if(st)return st;}
        yield();
    }
    packet(NOP,0,0,seq,0);if(!exchange())return 4;
    return checkAck(seq,h-rows,DATA);
}
// AI 状态只需要4字节；沿用V8固定SPI包和CRC，避免改动DMA驱动。
static uint8_t aiStatus(WiFiClient &c,uint32_t seq){
    memset(tx+16,0,PAYLOAD);
    if(!readExact(c,tx+16,4,5000))return 6;
    const uint8_t *a=tx+16;
    if(a[0]>3||a[1]>100||a[3]||(a[0]==2?(a[2]<1||a[2]>20):a[2]!=0))return 3;
    packet(AI,0,0,seq,0);if(!exchange())return 4;
    packet(NOP,0,0,seq,0);if(!exchange())return 4;
    return checkAck(seq,0,AI);
}
static bool networkAck(WiFiClient &c,uint32_t seq,uint8_t status){
    uint8_t a[12]={'W','8','N','A',0,0,0,0,0,0,0,0};
    put32(a+4,seq);a[8]=status;
    return c.write(a,sizeof a)==sizeof a;
}
void setup(){
    Serial.begin(115200);
    digitalWrite(PIN_CS,HIGH);pinMode(PIN_CS,OUTPUT);
    // ESP8266 has no normal GPIO4 pulldown; STM32 drives this line.
    pinMode(PIN_READY,INPUT);
    SPI.begin();SPI.setHwCs(false);
    WiFi.persistent(false);WiFi.mode(WIFI_AP);
    if(!WiFi.softAP(SSID,PASSWORD,6,false,1))Serial.println("AP FAILED");
    server.begin();server.setNoDelay(true);
    Serial.printf("\nV9 AP %s  IP: %s  TCP:5008  SPI:%lu\n",SSID,WiFi.softAPIP().toString().c_str(),(unsigned long)CAMERA_SPI_HZ);
}
void loop(){
    WiFiClient c=server.available();if(!c){delay(1);return;}
    c.setNoDelay(true);Serial.println("Phone connected");
    bool active=false;
    while(c.connected()||c.available()){
        uint8_t h[16];
        if(!readExact(c,h,sizeof h,120000))break;
        uint8_t type=h[4],mode=h[5];
        uint32_t len=get32(h+8),seq=get32(h+12);
        uint8_t st=1;
        if(memcmp(h,"W8N1",4)||h[6]||h[7])break;
        if((type==PING||type==STOP)&&!mode&&!len){
            st=control(type,seq);if(!st)active=type==PING;
        }else if(type==DATA&&mode<=1&&len==(mode?153600UL:38400UL)&&active)st=frame(c,mode,seq);
        else if(type==AI&&!mode&&len==4&&active)st=aiStatus(c,seq);
        else st=3;
        if(!networkAck(c,seq,st)||st){Serial.printf("Transfer status %u\n",st);break;}
    }
    c.stop();
    if(active)control(STOP,0);
    Serial.println("Phone disconnected");
}
