package de.heimnetz.remote;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public final class ShareFixtureProvider extends ContentProvider {
    static final String AUTHORITY="de.heimnetz.remote.test.files";
    private byte[] content(Uri uri) {
        if("image.png".equals(uri.getLastPathSegment()))return Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a0xkAAAAASUVORK5CYII=");
        return "%PDF-1.4\n1 0 obj<< /Type /Catalog /Pages 2 0 R >>endobj\n2 0 obj<< /Type /Pages /Count 0 /Kids [] >>endobj\n%%EOF\n"
            .getBytes(StandardCharsets.US_ASCII);
    }
    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri uri){
        return "image.png".equals(uri.getLastPathSegment())?"image/png":"application/pdf";
    }
    @Override public Cursor query(Uri uri,String[] fields,String filter,String[] args,String sort){
        MatrixCursor results=new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE});
        results.addRow(new Object[]{uri.getLastPathSegment(),content(uri).length});
        return results;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if(!"r".equals(mode))throw new FileNotFoundException("Nur lesbar");
        byte[] bytes=content(uri);
        try{
            ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createPipe();
            new Thread(()->{
                try(OutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])){out.write(bytes);}
                catch(IOException ignored){}
            }).start();
            return pipe[0];
        }catch(IOException e){throw new FileNotFoundException("Testdatei nicht verfügbar");}
    }
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String where,String[] args){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String where,String[] args){throw new UnsupportedOperationException();}
}
