package de.heimnetz.remote;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Parcelable;
import android.provider.OpenableColumns;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class SharedContent {
    static final String LINK="text/uri-list";
    static final long MAX_BYTES=32L*1024*1024;
    private static final Set<String> FILE_TYPES=new HashSet<>(Arrays.asList(
        "image/jpeg","image/png","image/gif","image/webp","application/pdf"));
    final String mime, link;
    final Uri file;

    private SharedContent(String mime,String link,Uri file){this.mime=mime;this.link=link;this.file=file;}

    static SharedContent from(Intent intent,ContentResolver resolver) throws IOException {
        if(!Intent.ACTION_SEND.equals(intent.getAction()))throw new IOException("Bitte einen Inhalt über das Teilen-Menü senden.");
        ClipData clips=intent.getClipData();
        if(clips!=null&&clips.getItemCount()>1)throw new IOException("Bitte jeweils eine Datei oder einen Link teilen.");
        Parcelable stream=intent.getParcelableExtra(Intent.EXTRA_STREAM);
        Uri uri=stream instanceof Uri?(Uri)stream:null;
        Uri clipped=clips==null?null:clips.getItemAt(0).getUri();
        if(uri==null&&clipped!=null&&"content".equals(clipped.getScheme()))uri=clipped;
        if(uri!=null){
            if(!"content".equals(uri.getScheme()))throw new IOException("Diese Datei ist nicht über Android freigegeben.");
            String mime=resolver.getType(uri);
            if(mime==null||mime.equals("application/octet-stream")||mime.equals("image/*"))mime=intent.getType();
            if(!FILE_TYPES.contains(mime))throw new IOException("Unterstützt werden JPEG, PNG, GIF, WebP und PDF.");
            return new SharedContent(mime,null,uri);
        }
        CharSequence value=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if(value==null&&clips!=null)value=clips.getItemAt(0).getText();
        if(value==null&&clipped!=null)value=clipped.toString();
        if(value==null)throw new IOException("Android hat keinen Link und keine Datei übergeben.");
        String text=value.toString().trim();
        if(text.length()>4096)throw new IOException("Der geteilte Text ist für einen Link zu lang.");
        List<String> urls=new ArrayList<>();
        for(String word:text.split("\\s+"))if(validLink(word))urls.add(word);
        if(urls.size()!=1)throw new IOException("Bitte genau einen HTTP- oder HTTPS-Link teilen.");
        return new SharedContent(LINK,urls.get(0),null);
    }

    static boolean validLink(String value){
        try{
            URI uri=new URI(value);
            String scheme=uri.getScheme();
            return ("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme))&&
                uri.getHost()!=null&&uri.getRawUserInfo()==null&&uri.getPort()!=0&&uri.getPort()<=65535&&
                value.getBytes(StandardCharsets.UTF_8).length<=4096;
        }catch(Exception e){return false;}
    }

    String description(ContentResolver resolver){
        if(link!=null)return link;
        try(Cursor row=resolver.query(file,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(row!=null&&row.moveToFirst()&&!row.isNull(0)){
                String name=row.getString(0);
                if(!name.isEmpty())return name.substring(0,Math.min(220,name.length()));
            }
        }catch(RuntimeException ignored){}
        return mime.equals("application/pdf")?"PDF-Dokument":"Geteiltes Bild";
    }

    void stage(ContentResolver resolver,File out,long limit) throws IOException {
        try(InputStream in=link==null?resolver.openInputStream(file):new ByteArrayInputStream(link.getBytes(StandardCharsets.UTF_8));
            OutputStream output=new FileOutputStream(out)){
            if(in==null)throw new IOException("Datei kann nicht gelesen werden.");
            long total=0;byte[] buffer=new byte[65536];int count;
            while((count=in.read(buffer))!=-1){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                if((total+=count)>limit)throw new IOException("Die Datei ist größer als das Limit des MediaPC.");
                output.write(buffer,0,count);
            }
            if(total==0)throw new IOException("Die geteilte Datei ist leer.");
        }
    }
}
