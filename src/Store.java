package de.heimnetz.remote;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.util.*;
import org.json.JSONObject;
import java.nio.*;
import java.nio.charset.*;


class Store implements Serializable {
    private static final long serialVersionUID=1;
    static String id(){return UUID.randomUUID().toString().replace("-","");}
    static class Action implements Serializable {
        private static final long serialVersionUID=1;
        final String key;
        String name, description;
        boolean privileged;
        Action(String key){this.key=key;}
        static Action from(JSONObject json) throws Exception {
            Action action=new Action(json.getString("id"));
            action.name=json.getString("name");
            action.description=json.getString("description");
            action.privileged=json.getBoolean("privileged");
            return action;
        }
        String label(){
            if(name!=null&&!name.isEmpty())return name;
            switch(key){
                case "wake": return "Aufwecken";
                case "shutdown": return "Herunterfahren";
                case "update": return "Update/Upgrade";
                default: return key;
            }
        }
    }
    static class Device implements Serializable {
        private static final long serialVersionUID=1;
        String id=id(), name,mac="";
        String apiUrl, certificate, credential;
        Device(String name){this.name=name;}
        boolean ready(){return apiUrl!=null&&certificate!=null&&credential!=null;}
    }
    static class Job implements Serializable {
        private static final long serialVersionUID=1;
        final String uid;
        long time;
        final Device target;
        final Action action;
        String state="requested",output="",note="",code="–";
        boolean accepted;
        boolean api, truncated, blocked, outputPending;
        transient long retryAfter;
        transient int retryCount;
        transient boolean fetchRequested;
        boolean shared, discovered;
        int availableOutput;
        long sequence;
        String deviceName;
        String reason, base, pin, credential;
        byte[] rawOutput;
        Job(Device d,Action a,boolean wake){
            this(d,a,wake,UUID.randomUUID().toString(),System.currentTimeMillis());
        }
        Job(Device d,Action a,boolean wake,String uid,long time){
            this.uid=uid;this.time=time;
            target=d;action=a;api=!wake;
            base=d.apiUrl;pin=d.certificate;credential=d.credential;
        }
        int offset(){return rawOutput==null?0:rawOutput.length;}
        boolean needsPoll(){
            return api&&!blocked&&(!done()||fetchRequested||!discovered&&outputPending);
        }
        boolean canLoadOutput(){return discovered&&!blocked&&availableOutput>offset();}
        String networkKey(){return api?base+"|"+pin+"|"+uid:uid;}
        String decoded(){
            if(rawOutput==null)return output;
            CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE);
            CharBuffer text=CharBuffer.allocate(rawOutput.length);
            decoder.decode(ByteBuffer.wrap(rawOutput),text,done()&&!outputPending);
            text.flip();
            return text.toString();
        }
        boolean done(){return state.matches("success|succeeded|failed|timed_out|interrupted|cancelled")
            ||(!api&&"unknown".equals(state));}
        String label(){
            switch(state){
                case "requested": return "Angefordert";
                case "accepted": return "Angenommen";
                case "queued": return "Wartet";
                case "running": return "Läuft";
                case "timed_out": return "Zeitlimit überschritten";
                case "interrupted": return "Unterbrochen · Ergebnis unbekannt";
                case "cancelled": return "Abgebrochen";
                case "succeeded":
                case "success": return "Erfolgreich";
                case "failed": return "Fehlgeschlagen";
                default: return "Ergebnis unbekannt";
            }
        }
        void response(JSONObject json) throws Exception {
            if(!uid.equals(json.getString("job_id"))||!action.key.equals(json.getString("action")))
                throw new IOException("Abweichende Auftragsdaten");
            String next=json.getString("state");
            if(!next.matches("queued|running|succeeded|failed|timed_out|interrupted|cancelled"))
                throw new IOException("Unbekannter Auftragszustand");
            int offset=offset(), nextOffset=json.getInt("next_offset"), size=json.getInt("output_size");
            byte[] chunk=Base64.getDecoder().decode(json.getString("output_base64"));
            if(json.getInt("offset")!=offset||nextOffset<offset||nextOffset>size||size>1048576||
                chunk.length!=nextOffset-offset||chunk.length>65536||(nextOffset==offset&&size>offset))
                throw new IOException("Unplausible Seitengrenzen");
            String newCode=json.isNull("exit_code")?"–":Integer.toString(json.getInt("exit_code"));
            boolean cut=json.getBoolean("output_truncated");
            if(chunk.length>0){
                rawOutput=Arrays.copyOf(rawOutput==null?new byte[0]:rawOutput,nextOffset);
                System.arraycopy(chunk,0,rawOutput,offset,chunk.length);
            }
            accepted=true;
            state=next;
            code=newCode;
            reason=json.isNull("reason")?null:json.getString("reason");
            truncated=cut;
            sequence=json.optLong("sequence",sequence);
            if(!json.isNull("device_name"))deviceName=json.getString("device_name");
            if(!json.isNull("action_name"))action.name=json.getString("action_name");
            availableOutput=size;
            outputPending=nextOffset<size;
            if(!outputPending)fetchRequested=false;
            note="";
        }
    }
    List<Device> devices=new ArrayList<>();
    List<Job> jobs=new ArrayList<>();
    private transient AtomicFile file;
    static Store open(Context context) throws Exception {
        AtomicFile file=new AtomicFile(new File(context.getFilesDir(),"profiles.bin"));
        Store store;
        if(file.getBaseFile().exists() || new File(file.getBaseFile()+".bak").exists()){
            try(ObjectInputStream stream=new ObjectInputStream(file.openRead())){
                store=(Store)stream.readObject();
            }
            for(Job j:store.jobs) if(!j.api&&!j.done()){
                j.state="unknown"; j.note="Letzter Stand gespeichert. Status erneut prüfen.";
            }
        } else {
            store=new Store();
            for(String name:new String[]{"wozi","Arnold","azi","octopi"}) store.devices.add(new Device(name));
        }
        store.file=file;
        return store;
    }
    boolean save(){
        FileOutputStream out=null;
        try {
            out=file.startWrite();
            ObjectOutputStream stream=new ObjectOutputStream(out);
            stream.writeObject(this);
            stream.flush();
            file.finishWrite(out);
            return true;
        }catch(IOException ex){if(out!=null) file.failWrite(out);return false;}
    }
}
