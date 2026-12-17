package de.heimnetz.remote;

import java.io.IOException;
import java.util.*;
import org.json.*;
import static de.heimnetz.remote.Store.*;

final class SharedJobs {
    static final class Summary {
        final String uid, action, name, deviceName, state, code, reason;
        final long created, sequence;
        final int size;
        final boolean truncated;
        Summary(JSONObject json) throws Exception {
            uid=json.getString("job_id");
            Api.path(uid);
            action=json.getString("action");
            name=json.optString("action_name",null);
            deviceName=json.isNull("device_name")?null:json.getString("device_name");
            sequence=json.optLong("sequence",0);
            state=json.getString("state");
            if(!state.matches("queued|running|succeeded|failed|timed_out|interrupted|cancelled"))
                throw new IOException("Unbekannter Auftragszustand");
            code=json.isNull("exit_code")?"–":Integer.toString(json.getInt("exit_code"));
            reason=json.isNull("reason")?null:json.getString("reason");
            created=Math.round(json.getDouble("created")*1000);
            size=json.getInt("output_size");
            if(size<0||size>1048576)throw new IOException("Ungültige Ausgabegröße");
            truncated=json.getBoolean("output_truncated");
        }
        boolean active(){return state.equals("queued")||state.equals("running");}
    }
    static final class Snapshot {
        final Map<String,Summary> jobs=new LinkedHashMap<>();
        String nextBefore;
        boolean complete;
    }
    static Snapshot page(Api api,String token,String before) throws Exception {
        JSONObject response=api.jobPage(token,before);
        JSONArray rows=response.getJSONArray("jobs");
        if(rows.length()>50)throw new IOException("Zu viele Aufträge");
        Snapshot snapshot=new Snapshot();
        for(int i=0;i<rows.length();i++){
            Summary summary=new Summary(rows.getJSONObject(i));
            snapshot.jobs.put(summary.uid,summary);
        }
        snapshot.nextBefore=response.isNull("next_before")?null:response.getString("next_before");
        if(snapshot.nextBefore!=null&&(!snapshot.nextBefore.matches("[1-9][0-9]{0,20}")||
            before!=null&&new java.math.BigInteger(snapshot.nextBefore).compareTo(new java.math.BigInteger(before))>=0))
            throw new IOException("Ungültige Auftragsseiten");
        snapshot.complete=before==null&&snapshot.nextBefore==null;
        return snapshot;
    }
    static boolean sameServer(Device device,Job job){
        return job.api&&Objects.equals(device.apiUrl,job.base)&&Objects.equals(device.certificate,job.pin);
    }
    static Job exclusiveJob(Device target,Action action,List<Job> jobs){
        for(Job job:jobs){
            if(sameServer(target,job)&&!job.done()&&!job.blocked&&
                action.key.equals(job.action.key))return job;
        }
        return null;
    }
    static boolean merge(Device device,List<Job> jobs,Snapshot snapshot,Set<String> busy){
        Map<String,Job> existing=new HashMap<>();
        for(Job job:jobs)if(sameServer(device,job))existing.put(job.uid,job);
        boolean changed=false;
        for(Summary summary:snapshot.jobs.values()){
            Job job=existing.get(summary.uid);
            if(job==null){
                Action action=new Action(summary.action);
                job=new Job(device,action,false,summary.uid,summary.created);
                job.discovered=true;
                jobs.add(job);
                changed=true;
            }else if(busy.contains(job.networkKey())||!job.action.key.equals(summary.action)){
                continue;
            }
            // A paginated snapshot can be older than the most recent status response.
            if(job.done()&&summary.active()||job.state.equals("running")&&summary.state.equals("queued"))continue;
            boolean terminal=!summary.active();
            if(!job.shared||!job.accepted||!job.state.equals(summary.state)||!job.code.equals(summary.code)||
                !Objects.equals(job.reason,summary.reason)||job.availableOutput<summary.size||
                job.time!=summary.created||
                job.truncated!=summary.truncated||job.sequence!=summary.sequence||!Objects.equals(job.deviceName,summary.deviceName)||
                (summary.name!=null&&!Objects.equals(job.action.name,summary.name))||
                !Objects.equals(job.credential,device.credential)||job.blocked)changed=true;
            job.shared=true;
            job.accepted=true;
            job.blocked=false;
            job.credential=device.credential;
            job.time=summary.created;
            job.state=summary.state;
            job.code=summary.code;
            job.reason=summary.reason;
            job.truncated=summary.truncated;
            if(summary.name!=null)job.action.name=summary.name;
            job.sequence=summary.sequence;
            job.deviceName=summary.deviceName;
            job.availableOutput=Math.max(job.availableOutput,Math.max(job.offset(),summary.size));
            job.outputPending=job.offset()<job.availableOutput;
            if(terminal&&!job.outputPending)job.fetchRequested=false;
        }
        if(snapshot.complete){
            changed|=jobs.removeIf(job->sameServer(device,job)&&job.shared&&job.done()&&
                !snapshot.jobs.containsKey(job.uid)&&!busy.contains(job.networkKey()));
        }
        if(changed)jobs.sort(Comparator.comparingLong((Job j)->j.time).thenComparingLong(j->j.sequence).reversed().thenComparing(j->j.uid));
        return changed;
    }
}
