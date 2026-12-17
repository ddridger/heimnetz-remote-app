package de.heimnetz.remote;

import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.Collections;
import java.util.Map;

final class QrCode {
    private static final Map<DecodeHintType,?> HINTS=
        Collections.singletonMap(DecodeHintType.CHARACTER_SET,"UTF-8");

    private QrCode(){}

    static String decode(byte[] nv21,int width,int height){
        if(nv21==null||width<=0||height<=0||(long)width*height>nv21.length)return null;
        PlanarYUVLuminanceSource image=new PlanarYUVLuminanceSource(nv21,width,height,0,0,width,height,false);
        try{return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(image)),HINTS).getText();}
        catch(ReaderException e){return null;}
    }
}
