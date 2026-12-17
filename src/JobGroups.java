package de.heimnetz.remote;

import java.util.*;
import static de.heimnetz.remote.Store.*;

final class JobGroups {
    static final int RECENT_LIMIT=5, PAGE_SIZE=20;
    private static final Comparator<Job> NEWEST=Comparator.comparingLong((Job j)->j.time)
        .thenComparingLong(j->j.sequence).reversed().thenComparing(j->j.uid);

    static final class Group {
        final String key, name;
        final Device device;
        final List<Job> active=new ArrayList<>(), completed=new ArrayList<>();
        Group(String key,Device device){
            this.key=key;this.device=device;name=device.name;
        }
        List<Job> recent(){return completed.subList(0,Math.min(RECENT_LIMIT,completed.size()));}
        List<Job> page(int page){
            int from=Math.min(completed.size(),page*PAGE_SIZE);
            return completed.subList(from,Math.min(completed.size(),from+PAGE_SIZE));
        }
    }

    private static String endpoint(String base,String pin){return "server:"+base+"|"+pin;}
    static String key(Device device){
        return device.ready()?endpoint(device.apiUrl,device.certificate):"device:"+device.id;
    }

    static Map<String,Group> collect(List<Device> devices,List<Job> jobs){
        Map<String,Group> groups=new LinkedHashMap<>();
        Map<String,Device> profiles=new HashMap<>();
        for(Device device:devices){
            profiles.put(device.id,device);
            if(device.ready())groups.putIfAbsent(key(device),new Group(key(device),device));
        }
        for(Job job:jobs){
            Device device=profiles.getOrDefault(job.target.id,job.target);
            String key=key(device);
            if(job.api&&job.base!=null&&job.pin!=null){
                String original=endpoint(job.base,job.pin);
                if(groups.containsKey(original)||!profiles.containsKey(job.target.id))key=original;
            }
            Group group=groups.get(key);
            if(group==null){group=new Group(key,device);groups.put(key,group);}
            if(job.done()||job.blocked)group.completed.add(job);
            else group.active.add(job);
        }
        for(Group group:groups.values()){
            group.active.sort(NEWEST);
            group.completed.sort(NEWEST);
        }
        return groups;
    }
}
