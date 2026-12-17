package de.heimnetz.remote;

import java.io.IOException;
import java.net.*;
import java.util.Arrays;
import javax.net.ssl.*;

final class MinimumTls extends SSLSocketFactory {
    private final SSLSocketFactory delegate;
    MinimumTls(SSLSocketFactory delegate){this.delegate=delegate;}

    private Socket configure(Socket socket){
        SSLSocket tls=(SSLSocket)socket;
        String[] protocols=Arrays.stream(tls.getSupportedProtocols())
            .filter(version->version.equals("TLSv1.2")||version.equals("TLSv1.3"))
            .toArray(String[]::new);
        tls.setEnabledProtocols(protocols);
        return tls;
    }
    public String[] getDefaultCipherSuites(){return delegate.getDefaultCipherSuites();}
    public String[] getSupportedCipherSuites(){return delegate.getSupportedCipherSuites();}
    public Socket createSocket() throws IOException {return configure(delegate.createSocket());}
    public Socket createSocket(Socket socket,String host,int port,boolean close) throws IOException {
        return configure(delegate.createSocket(socket,host,port,close));
    }
    public Socket createSocket(String host,int port) throws IOException {
        return configure(delegate.createSocket(host,port));
    }
    public Socket createSocket(String host,int port,InetAddress local,int localPort) throws IOException {
        return configure(delegate.createSocket(host,port,local,localPort));
    }
    public Socket createSocket(InetAddress host,int port) throws IOException {
        return configure(delegate.createSocket(host,port));
    }
    public Socket createSocket(InetAddress host,int port,InetAddress local,int localPort) throws IOException {
        return configure(delegate.createSocket(host,port,local,localPort));
    }
}
