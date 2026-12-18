package de.heimnetz.remote;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.ext.SdkExtensions;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

final class LanDiscovery {
    static final String TYPE="_heimnetz-remote._tcp.";
    private static final long INITIAL_WAIT_MS=2400;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final NsdManager nsd;
    private final ConnectivityManager connectivity;
    private final WifiManager wifi;
    private final Map<String,Endpoint> endpoints=new LinkedHashMap<>();
    private Session session;
    private long waitUntil;
    private WifiManager.MulticastLock multicast;
    private boolean watching;
    private String networkKey;
    private final Runnable networkChanged=()->{
        if(session==null)return;
        String current=networkKey();
        if(!current.equals(networkKey)){
            networkKey=current;
            restart();
        }
    };
    private final ConnectivityManager.NetworkCallback networks=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network network){changed();}
        @Override public void onLost(Network network){changed();}
        @Override public void onLinkPropertiesChanged(Network network,LinkProperties properties){changed();}
        private void changed(){
            main.removeCallbacks(networkChanged);
            main.postDelayed(networkChanged,250);
        }
    };

    static final class Endpoint {
        final String pin;
        final Inet4Address address;
        final int port;
        private Network verifiedNetwork;
        private long verifiedUntil;

        private Endpoint(String pin,Inet4Address address,int port){
            this.pin=pin;this.address=address;this.port=port;
        }

        synchronized boolean verified(Network network){
            return network.equals(verifiedNetwork)&&SystemClock.elapsedRealtime()<verifiedUntil;
        }

        synchronized void remember(Network network){
            verifiedNetwork=network;
            verifiedUntil=SystemClock.elapsedRealtime()+15000;
        }

        synchronized void forget(){
            verifiedNetwork=null;
            verifiedUntil=0;
        }

        static Endpoint from(Map<String,byte[]> records,int port) {
            if(!"v1".equals(record(records,"api"))||port<1||port>65535)return null;
            String pin=record(records,"fp");
            String ip=record(records,"ip");
            if(!pin.matches("[0-9a-f]{64}")||!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))return null;
            String[] parts=ip.split("\\.");
            byte[] binary=new byte[4];
            for(int i=0;i<binary.length;i++){
                int octet=Integer.parseInt(parts[i]);
                if(octet>255)return null;
                binary[i]=(byte)octet;
            }
            try{
                Inet4Address address=(Inet4Address)InetAddress.getByAddress(binary);
                if(address.isAnyLocalAddress()||address.isLoopbackAddress()||
                        address.isMulticastAddress()||address.isLinkLocalAddress()||
                        (binary[0]&255)>=224)return null;
                return new Endpoint(pin,address,port);
            }catch(java.net.UnknownHostException invalid){
                return null;
            }
        }

        private static String record(Map<String,byte[]> records,String key){
            byte[] bytes=records.get(key);
            return bytes==null?"":new String(bytes,StandardCharsets.US_ASCII);
        }
    }

    LanDiscovery(Context context){
        Context app=context.getApplicationContext();
        nsd=app.getSystemService(NsdManager.class);
        connectivity=app.getSystemService(ConnectivityManager.class);
        wifi=app.getSystemService(WifiManager.class);
    }

    void start(){
        if(nsd==null||session!=null)return;
        if(wifi!=null&&(Build.VERSION.SDK_INT<33||
                (Build.VERSION.SDK_INT==33&&SdkExtensions.getExtensionVersion(33)<7))){
            try{
                multicast=wifi.createMulticastLock("heimnetz-remote");
                multicast.setReferenceCounted(false);
                multicast.acquire();
            }catch(SecurityException unavailable){multicast=null;}
        }
        networkKey=networkKey();
        if(connectivity!=null)try{
            NetworkRequest request=new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build();
            connectivity.registerNetworkCallback(request,networks);
            watching=true;
        }catch(RuntimeException unavailable){}
        restart();
    }

    private void restart(){
        Session old=session;
        session=new Session();
        if(old!=null)stopDiscovery(old);
        synchronized(endpoints){
            endpoints.clear();
            waitUntil=SystemClock.elapsedRealtime()+INITIAL_WAIT_MS;
        }
        try{nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,session);}
        catch(RuntimeException unavailable){stop();}
    }

    void stop(){
        Session old=session;
        session=null;
        if(old!=null)stopDiscovery(old);
        main.removeCallbacks(networkChanged);
        if(watching){
            connectivity.unregisterNetworkCallback(networks);
            watching=false;
        }
        if(multicast!=null){multicast.release();multicast=null;}
        synchronized(endpoints){
            endpoints.clear();
            waitUntil=0;
            endpoints.notifyAll();
        }
    }

    private void stopDiscovery(Session old){
        try{nsd.stopServiceDiscovery(old);}
        catch(RuntimeException ignored){}
    }

    List<Endpoint> matches(String pin,boolean wait){
        synchronized(endpoints){
            while(true){
                List<Endpoint> found=new ArrayList<>();
                for(Endpoint endpoint:endpoints.values())if(endpoint.pin.equalsIgnoreCase(pin))found.add(endpoint);
                long remaining=waitUntil-SystemClock.elapsedRealtime();
                if(!found.isEmpty()||!wait||remaining<=0)return found;
                try{endpoints.wait(remaining);}
                catch(InterruptedException stopped){Thread.currentThread().interrupt();return found;}
            }
        }
    }

    Network localNetwork(Inet4Address address){
        if(connectivity==null)return null;
        for(Network network:connectivity.getAllNetworks()){
            LinkProperties properties=localLink(network);
            if(properties==null)continue;
            for(LinkAddress link:properties.getLinkAddresses()){
                if(link.getAddress() instanceof Inet4Address&&
                        sameSubnet(link.getAddress().getAddress(),address.getAddress(),link.getPrefixLength()))return network;
            }
        }
        return null;
    }

    private LinkProperties localLink(Network network){
        NetworkCapabilities caps=connectivity.getNetworkCapabilities(network);
        return caps!=null&&(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))?connectivity.getLinkProperties(network):null;
    }

    private String networkKey(){
        TreeSet<String> addresses=new TreeSet<>();
        if(connectivity!=null)for(Network network:connectivity.getAllNetworks()){
            LinkProperties link=localLink(network);
            if(link!=null)for(LinkAddress address:link.getLinkAddresses()){
                if(address.getAddress() instanceof Inet4Address)addresses.add(network+":"+address);
            }
        }
        return addresses.toString();
    }

    static boolean sameSubnet(byte[] local,byte[] remote,int prefix){
        if(prefix<=0||prefix>32||local.length!=4||remote.length!=4)return false;
        for(int i=0;i*8<prefix;i++){
            int bits=Math.min(8,prefix-i*8);
            if(((local[i]^remote[i])&(0xff<<(8-bits)))!=0)return false;
        }
        return true;
    }

    private final class Session implements NsdManager.DiscoveryListener {
        final Map<String,NsdServiceInfo> pending=new LinkedHashMap<>();
        String resolving;
        boolean lost;

        @Override public void onDiscoveryStarted(String type){
            main.post(()->{if(session!=this)stopDiscovery(this);});
        }
        @Override public void onDiscoveryStopped(String type){}
        @Override public void onStartDiscoveryFailed(String type,int code){main.post(this::failed);}
        @Override public void onStopDiscoveryFailed(String type,int code){main.post(this::failed);}
        private void failed(){if(session==this)stop();}

        @Override public void onServiceFound(NsdServiceInfo info){
            main.post(()->{
                if(session!=this||pending.size()>=96)return;
                pending.put(info.getServiceName(),info);
                resolveNext();
            });
        }

        @Override public void onServiceLost(NsdServiceInfo info){
            main.post(()->{
                if(session!=this)return;
                String name=info.getServiceName();
                pending.remove(name);
                if(name.equals(resolving))lost=true;
                synchronized(endpoints){endpoints.remove(name);}
            });
        }

        private void resolveNext(){
            if(session!=this||resolving!=null||pending.isEmpty())return;
            NsdServiceInfo info=pending.values().iterator().next();
            String name=info.getServiceName();
            pending.remove(name);
            resolving=name;
            lost=false;
            try{
                nsd.resolveService(info,new NsdManager.ResolveListener(){
                    @Override public void onResolveFailed(NsdServiceInfo service,int code){
                        main.post(()->complete(name,null));
                    }
                    @Override public void onServiceResolved(NsdServiceInfo service){
                        Endpoint endpoint=Endpoint.from(service.getAttributes(),service.getPort());
                        main.post(()->complete(name,endpoint));
                    }
                });
            }catch(RuntimeException unavailable){complete(name,null);}
        }

        private void complete(String name,Endpoint endpoint){
            if(session!=this)return;
            if(!lost&&endpoint!=null)synchronized(endpoints){
                if(endpoints.size()<96||endpoints.containsKey(name))endpoints.put(name,endpoint);
                endpoints.notifyAll();
            }
            resolving=null;
            resolveNext();
        }
    }
}
