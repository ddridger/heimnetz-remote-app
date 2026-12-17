package de.heimnetz.remote;

import java.net.*;
import java.io.*;

final class Network {
    static byte[] magic(String mac) {
        if (!mac.matches("(?i)[0-9a-f]{2}([:-][0-9a-f]{2}){5}"))
            throw new IllegalArgumentException("MAC-Adresse prüfen");
        byte[] packet = new byte[102];
        for (int i=0;i<6;i++) {
            packet[i]=(byte)255;
            byte b=(byte)Integer.parseInt(mac.substring(3*i,3*i+2),16);
            for (int j=0;j<16;j++) packet[6+j*6+i]=b;
        }
        return packet;
    }

    static void wake(String mac) throws IOException {
        byte[] data=magic(mac);
        try(DatagramSocket socket=new DatagramSocket()){
            socket.setBroadcast(true);
            socket.send(new DatagramPacket(data,data.length,InetAddress.getByName("255.255.255.255"),9));
        }
    }

}
