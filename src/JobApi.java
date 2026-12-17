package de.heimnetz.remote;

import org.json.JSONObject;

final class JobApi {
    static final class Result {
        boolean acknowledged;
        JSONObject status;
        Exception error;
    }
    static Result advance(Api api,String token,String uid,String action,boolean accepted,int offset){
        Result result=new Result();
        try{
            if(!accepted){
                api.start(token,uid,action);
                result.acknowledged=true;
            }
            result.status=api.status(token,uid,offset);
        }catch(Exception e){result.error=e;}
        return result;
    }
}
