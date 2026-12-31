package com.example.stm32camera;
import java.io.IOException;
interface CameraLink {
    void start() throws IOException;
    void stop();
    void send(byte[] rgb) throws IOException;
    void close();
}
