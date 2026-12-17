package de.heimnetz.remote;
public class Local {
    public static void main(String[] args) {
        byte[] packet=Network.magic("01-23-45-67-89-ab");
        assert packet.length==102;
        for(int i=0;i<6;i++)assert packet[i]==-1;
        for(int i=6;i<102;i++)assert (packet[i]&255)==1+(i%6)*34;
        try{Network.magic("01:23");throw new AssertionError();}
        catch(IllegalArgumentException expected){}
        System.out.println("WoL 102 bytes and invalid MAC OK");
    }
}
