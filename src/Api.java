package de.heimnetz.remote;

import android.net.Network;
import org.json.*;
import javax.net.ssl.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.util.*;

final class Api {
    interface Transport {
        JSONObject request(String method, String path, JSONObject body, String token, int... ok) throws Exception;
    }
    static final class Error extends IOException {
        final int status;
        final String reason, activeJobId, activeState;
        Error(int status,String reason,String activeJobId,String activeState){
            super(reason);this.status=status;this.reason=reason;
            this.activeJobId=activeJobId;this.activeState=activeState;
        }
    }
    static final class Pairing {
        final String serverName,url,pin,secret;
        static Pairing parse(String value) throws Exception {
            if(value.length()>4096)throw new IOException("Kopplungsdaten zu lang");
            JSONTokener input=new JSONTokener(value);
            Object data=input.nextValue();
            if(!(data instanceof JSONObject)||input.nextClean()!=0)
                throw new IOException("Kopplungsdaten müssen ein JSON-Objekt sein");
            return new Pairing((JSONObject)data);
        }
        private Pairing(JSONObject data) throws Exception {
            if(!"v1".equals(required(data,"api_version")))throw new IOException("API v1 erforderlich");
            serverName=required(data,"server_name");
            if(serverName.length()>253||serverName.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))
                throw new IOException("Rechnername ungültig");
            url=origin(required(data,"url"));
            pin=required(data,"certificate_sha256").toLowerCase(Locale.ROOT);
            if(!pin.matches("[0-9a-f]{64}"))throw new IOException("Zertifikat-Fingerabdruck ungültig");
            secret=required(data,"pairing_secret");
            if(data.has("expires_in")&&data.getInt("expires_in")<=0)throw new IOException("Kopplungscode abgelaufen");
        }
        private static String required(JSONObject data,String key) throws Exception {
            Object value=data.opt(key);
            if(!(value instanceof String)||((String)value).trim().isEmpty())
                throw new IOException("Kopplungsfeld fehlt oder ist ungültig");
            return (String)value;
        }
    }
    static String origin(String value) throws Exception {
        URI uri=new URI(value.trim());
        if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getRawUserInfo()!=null||
            uri.getRawQuery()!=null||uri.getRawFragment()!=null||uri.getPort()==0||uri.getPort()>65535||
            !(uri.getRawPath().isEmpty()||"/".equals(uri.getRawPath()))) throw new IOException("HTTPS-Adresse ohne Pfad erforderlich");
        return "https://"+uri.getRawAuthority().toLowerCase(Locale.ROOT);
    }
    static String path(String uid){
        if(!UUID.fromString(uid).toString().equals(uid)) throw new IllegalArgumentException("Ungültige Auftragskennung");
        return "/api/v1/jobs/"+uid;
    }
    private final Transport wire;
    private final Https channel;
    Api(Transport wire){this(wire,null);}
    private Api(Transport wire,Https channel){this.wire=wire;this.channel=channel;}
    JSONObject pair(String secret,String name) throws Exception {
        if(name.trim().isEmpty()||name.codePointCount(0,name.length())>80) throw new IOException("Gerätename muss 1 bis 80 Zeichen haben");
        JSONObject response=wire.request("POST","/api/v1/pair",new JSONObject().put("pairing_secret",secret).put("device_name",name),null,201);
        version(response);
        if(response.getString("device_id").isEmpty()||response.getString("token").isEmpty())throw new IOException("Unvollständige Kopplungsantwort");
        return response;
    }
    JSONArray actions(String token) throws Exception {
        JSONObject response=wire.request("GET","/api/v1/actions",null,token,200);
        version(response);
        return response.getJSONArray("actions");
    }
    JSONObject jobPage(String token,String cursor) throws Exception {
        String path="/api/v1/jobs?limit=50";
        if(cursor!=null)path+="&before="+URLEncoder.encode(cursor,"UTF-8");
        JSONObject response=wire.request("GET",path,null,token,200);
        version(response);
        return response;
    }
    void start(String token,String uid,String action) throws Exception {
        JSONObject response=wire.request("PUT",path(uid),new JSONObject().put("action_id",action),token,200,202);
        if(!uid.equals(response.getString("job_id")))throw new IOException("Abweichende Auftragskennung");
    }
    JSONObject status(String token,String uid,int offset) throws Exception {
        return wire.request("GET",path(uid)+"?offset="+offset,null,token,200);
    }
    void revoke(String token) throws Exception {
        if(!wire.request("DELETE","/api/v1/devices/self",null,token,200).getBoolean("revoked"))
            throw new IOException("Widerruf nicht bestätigt");
    }
    private static void version(JSONObject data) throws Exception {
        if(!"v1".equals(data.getString("api_version")))throw new IOException("Unbekannte API-Version");
    }

    JSONObject displayCapabilities(String token) throws Exception {
        JSONObject response=wire.request("GET","/api/v1/display",null,token,200);
        version(response);
        return response;
    }

    JSONObject displayStatus(String token,String id) throws Exception {
        return wire.request("GET",displayPath(id),null,token,200);
    }

    JSONObject displaySend(String token,String id,String mime,File file,java.util.function.IntConsumer progress) throws Exception {
        if(channel==null)throw new IOException("Upload nicht verfügbar");
        long length=file.length();
        try(InputStream input=new FileInputStream(file)){
            return channel.call("PUT",displayPath(id),mime,length,input,token,progress,200,202);
        }
    }

    private static String displayPath(String uid){
        return path(uid).replace("/jobs/","/display/");
    }

    static Api https(String base,String pin) throws Exception {
        return paired(base,pin,null);
    }

    static Api paired(String base,String pin,LanDiscovery discovery) throws Exception {
        Https channel=new Https(base,pin,discovery);
        return new Api(channel::json,channel);
    }

    private static final class Https {
        private final String origin;
        private final String fingerprint;
        private final CertificatePin verifier;
        private final SSLSocketFactory sockets;
        private final LanDiscovery discovery;

        private static final class Route {
            final Network network;
            final LanDiscovery.Endpoint endpoint;
            Route(Network network,LanDiscovery.Endpoint endpoint){this.network=network;this.endpoint=endpoint;}
        }

        Https(String base,String pin,LanDiscovery discovery) throws Exception {
            origin=origin(base);
            fingerprint=pin;
            this.discovery=discovery;
            verifier=new CertificatePin(pin);
            SSLContext ssl=SSLContext.getInstance("TLS");
            ssl.init(null,new TrustManager[]{verifier},null);
            sockets=new MinimumTls(ssl.getSocketFactory());
        }
        JSONObject json(String method,String path,JSONObject body,String token,int... ok) throws Exception {
            byte[] data=body==null?null:body.toString().getBytes(StandardCharsets.UTF_8);
            if(data!=null&&data.length>4096)throw new IOException("Anfrage zu groß");
            return call(method,path,"application/json",data==null?0:data.length,
                data==null?null:new ByteArrayInputStream(data),token,null,ok);
        }
        JSONObject call(String method,String path,String mime,long length,InputStream body,String token,java.util.function.IntConsumer progress,int... ok)
                throws Exception {
            boolean read="GET".equals(method);
            Route route=discovered(!read);
            try{
                return callAt(route,method,path,mime,length,body,token,progress,ok);
            }catch(IOException failure){
                // Schreibzugriffe laufen genau einmal. Eine verlorene Antwort lässt sich über die bestehende ID abfragen.
                if(!read||failure instanceof Error||discovery==null)throw failure;
                if(route!=null){
                    route.endpoint.forget();
                    return callAt(null,method,path,mime,length,body,token,progress,ok);
                }
                Route fallback=discovered(true);
                if(fallback==null)throw failure;
                return callAt(fallback,method,path,mime,length,body,token,progress,ok);
            }
        }

        private Route discovered(boolean wait){
            if(discovery==null)return null;
            int tried=0;
            for(LanDiscovery.Endpoint endpoint:discovery.matches(fingerprint,wait)){
                Network network=discovery.localNetwork(endpoint.address);
                if(network==null)continue;
                Route candidate=new Route(network,endpoint);
                if(endpoint.verified(network))return candidate;
                if(++tried>3)break;
                // Ankündigungen sind unbestätigt. Vor der ersten Nutzung das Ziel ohne Zugangsdaten prüfen.
                try{
                    HttpsURLConnection probe=connection(candidate,"/api/v1/actions",1000,1000);
                    try{
                        if(probe.getResponseCode()==401){
                            endpoint.remember(network);
                            return candidate;
                        }
                    }finally{probe.disconnect();}
                }catch(IOException unavailable){}
            }
            return null;
        }

        private HttpsURLConnection connection(Route route,String path,int connectTimeout,int readTimeout) throws IOException {
            HttpsURLConnection connection;
            if(route==null){
                connection=(HttpsURLConnection)new URL(origin+path).openConnection();
            }else{
                URL url=new URL("https",route.endpoint.address.getHostAddress(),route.endpoint.port,path);
                connection=(HttpsURLConnection)route.network.openConnection(url,Proxy.NO_PROXY);
                // Beim Koppeln wurde der ursprüngliche Host geprüft. Für die neu gefundene IP gilt weiterhin
                // exakt dasselbe vollständige Serverzertifikat, auch wenn die IP selbst nicht im Zertifikat steht.
                connection.setHostnameVerifier((host,session)->{
                    try{return verifier.matches(session.getPeerCertificates()[0]);}
                    catch(SSLPeerUnverifiedException|CertificateException failure){return false;}
                });
            }
            connection.setSSLSocketFactory(sockets);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            return connection;
        }

        private JSONObject callAt(Route route,String method,String path,String mime,long length,InputStream body,String token,
                java.util.function.IntConsumer progress,int... ok) throws Exception {
            HttpsURLConnection connection=connection(route,path,5000,6000);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept","application/json");
            connection.setRequestProperty("Content-Type",mime);
            if(token!=null)connection.setRequestProperty("Authorization","Bearer "+token);
            try {
                if(body!=null){
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(length);
                    try(OutputStream output=connection.getOutputStream()){
                        byte[] bytes=new byte[65536];int count;
                        long sent=0;int last=-5;
                        while((count=body.read(bytes))!=-1){
                            output.write(bytes,0,count);
                            sent+=count;
                            int percent=(int)(100*sent/Math.max(1,length));
                            if(progress!=null&&(percent-last>=5||percent==100)){
                                progress.accept(percent);last=percent;
                            }
                        }
                    }
                }
                int status=connection.getResponseCode();
                boolean expected=false;
                for(int code:ok)expected|=status==code;
                InputStream source=expected?connection.getInputStream():connection.getErrorStream();
                JSONObject response=new JSONObject();
                if(source!=null){
                    try(InputStream input=source;ByteArrayOutputStream result=new ByteArrayOutputStream()){
                        byte[] buffer=new byte[4096];int count;
                        while((count=input.read(buffer))!=-1){
                            if(result.size()+count>262144)throw new IOException("API-Antwort zu groß");
                            result.write(buffer,0,count);
                        }
                        if(expected)response=new JSONObject(result.toString("UTF-8"));
                        else try{response=new JSONObject(result.toString("UTF-8"));}catch(JSONException ignored){}
                    }
                }
                if(!expected)throw new Error(status,response.optString("error","http_"+status),
                    response.optString("active_job_id",""),response.optString("active_state",""));
                return response;
            } finally {connection.disconnect();}
        }
    }

    static final class CertificatePin implements X509TrustManager {
        final byte[] expected;
        CertificatePin(String hexadecimal) throws CertificateException {
            if(!hexadecimal.matches("(?i)[0-9a-f]{64}"))throw new CertificateException("Ungültiger Zertifikat-Fingerabdruck");
            expected=new byte[32];
            for(int i=0;i<32;i++)expected[i]=(byte)Integer.parseInt(hexadecimal.substring(i*2,i*2+2),16);
        }
        public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
        public void checkClientTrusted(X509Certificate[] chain,String type) throws CertificateException {
            throw new CertificateException("Dieser Client akzeptiert keine Client-Zertifikate");
        }
        public void checkServerTrusted(X509Certificate[] chain,String type) throws CertificateException {
            if(chain==null||chain.length==0)throw new CertificateException("Serverzertifikat fehlt");
            chain[0].checkValidity();
            if(!matches(chain[0]))throw new CertificateException("Serverzertifikat stimmt nicht überein");
        }
        boolean matches(java.security.cert.Certificate certificate) throws CertificateException {
            try{
                return MessageDigest.isEqual(expected,MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
            }catch(NoSuchAlgorithmException e){throw new CertificateException(e);}
        }
    }
}
