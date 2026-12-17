package de.heimnetz.remote;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;

public final class ShareFixtureSender extends Activity {
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        Intent share=new Intent(Intent.ACTION_SEND)
            .setClassName("de.heimnetz.remote","de.heimnetz.remote.DisplayShare");
        String mode=getIntent().getStringExtra("mode");
        if("image".equals(mode)||"pdf".equals(mode)){
            boolean image="image".equals(mode);
            Uri file=Uri.parse("content://"+ShareFixtureProvider.AUTHORITY+(image?"/image.png":"/test.pdf"));
            share.setType(image?"image/png":"application/pdf");
            share.setClipData(ClipData.newRawUri("Testdatei",file));
            share.putExtra(Intent.EXTRA_STREAM,file);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }else{
            share.setType("text/plain").putExtra(Intent.EXTRA_TEXT,"https://example.org/heimnetz-display");
        }
        startActivity(share);
        finish();
    }
}
