package de.heimnetz.remote;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class LanCheck extends Instrumentation {
    private String pin;

    @Override public void onCreate(Bundle arguments){
        super.onCreate(arguments);
        pin=arguments.getString("pin");
        start();
    }

    private static void require(boolean value,String stage){
        if(!value)throw new AssertionError(stage);
    }

    private static boolean await(BooleanSupplier condition) throws InterruptedException {
        long end=SystemClock.elapsedRealtime()+9000;
        do{
            if(condition.getAsBoolean())return true;
            Thread.sleep(100);
        }while(SystemClock.elapsedRealtime()<end);
        return false;
    }

    private final class Advertisement implements NsdManager.RegistrationListener,AutoCloseable {
        private final CountDownLatch registered=new CountDownLatch(1);
        private final NsdManager nsd;
        private boolean success;

        Advertisement(NsdManager nsd,int port) throws Exception {
            this.nsd=nsd;
            NsdServiceInfo service=new NsdServiceInfo();
            service.setServiceName("Heimnetz-Test-"+UUID.randomUUID());
            service.setServiceType(LanDiscovery.TYPE);
            service.setPort(port);
            service.setAttribute("api","v1");
            service.setAttribute("fp",pin);
            service.setAttribute("ip","10.0.2.2");
            nsd.registerService(service,NsdManager.PROTOCOL_DNS_SD,this);
            require(registered.await(9,TimeUnit.SECONDS)&&success,"Test-DNS-SD-Ankündigung");
        }

        @Override public void onServiceRegistered(NsdServiceInfo service){success=true;registered.countDown();}
        @Override public void onRegistrationFailed(NsdServiceInfo service,int code){registered.countDown();}
        @Override public void onServiceUnregistered(NsdServiceInfo service){}
        @Override public void onUnregistrationFailed(NsdServiceInfo service,int code){}
        @Override public void close(){nsd.unregisterService(this);}
    }

    @Override public void onStart(){
        Bundle result=new Bundle();
        Context context=getTargetContext();
        LanDiscovery lan=new LanDiscovery(context);
        try{
            NsdManager nsd=context.getSystemService(NsdManager.class);
            runOnMainSync(lan::start);
            String token=Api.https("https://localhost:18473",pin)
                .pair("fixture-A","Android-Test").getString("token");
            String offlineName="https://paired-only.invalid:18473";
            try{
                Api.https(offlineName,pin).displayCapabilities(token);
                throw new AssertionError("alter Name darf nicht auflösbar sein");
            }catch(IOException expected){
                require(!(expected instanceof Api.Error),"alter Name darf keinen HTTP-Server erreichen");
            }
            try(Advertisement good=new Advertisement(nsd,18473)){
                require(await(()->lan.matches(pin,false).stream().anyMatch(e->e.port==18473)), "DNS-SD-Auflösung");
                Api api=Api.paired(offlineName,pin,lan);
                require(api.displayCapabilities(token).getBoolean("ready"),"bekannter Bildschirm über neue IPv4");
                String transfer=UUID.randomUUID().toString();
                File file=File.createTempFile("lan-test-",".url",context.getCacheDir());
                try{
                    try(FileOutputStream content=new FileOutputStream(file)){
                        content.write("https://example.org/heimnetz-display".getBytes(StandardCharsets.UTF_8));
                    }
                    api.displaySend(token,transfer,"text/uri-list",file,null);
                    long until=SystemClock.elapsedRealtime()+9000;
                    while(!"opened".equals(api.displayStatus(token,transfer).getString("state"))){
                        require(SystemClock.elapsedRealtime()<until,"Anzeige-Empfänger öffnet den Testlink");
                        Thread.sleep(100);
                    }
                }finally{file.delete();}
            }
            require(await(()->lan.matches(pin,false).stream().noneMatch(e->e.port==18473)), "abgemeldeter Dienst entfernt");
            try(Advertisement forged=new Advertisement(nsd,18474)){
                require(await(()->lan.matches(pin,false).stream().anyMatch(e->e.port==18474)), "gefälschte Ankündigung sichtbar");
                try{
                    Api.paired(offlineName,pin,lan).displayCapabilities(token);
                    throw new AssertionError("abweichendes Zertifikat muss abgelehnt werden");
                }catch(IOException expected){
                    require(!(expected instanceof Api.Error),"abweichendes Zertifikat darf kein HTTP erreichen");
                }
            }
            result.putString("result","DNS-SD, Öffnen über neue IPv4 bei fehlendem DNS und Zurückweisung abweichender Zertifikate geprüft");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            result.putString("error",failure.toString());
            finish(Activity.RESULT_CANCELED,result);
        }finally{runOnMainSync(lan::stop);}
    }
}
