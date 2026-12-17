package de.heimnetz.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import java.io.IOException;

final class Tokens {
    private static final String ALIAS="HeimnetzRemote.ApiTokens.v1";
    private final SharedPreferences encrypted;
    Tokens(Context context){encrypted=context.getSharedPreferences("api_tokens",Context.MODE_PRIVATE);}
    private static synchronized SecretKey key() throws Exception {
        KeyStore keystore=KeyStore.getInstance("AndroidKeyStore");
        keystore.load(null);
        if(keystore.containsAlias(ALIAS))return (SecretKey)keystore.getKey(ALIAS,null);
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    void save(String ref,String token) throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        cipher.updateAAD(ref.getBytes(StandardCharsets.UTF_8));
        Base64.Encoder encoder=Base64.getEncoder();
        String value=encoder.encodeToString(cipher.getIV())+"."+encoder.encodeToString(cipher.doFinal(token.getBytes(StandardCharsets.UTF_8)));
        if(!encrypted.edit().putString(ref,value).commit())throw new IOException("Token konnte nicht gespeichert werden");
    }
    String read(String ref) throws Exception {
        String value=encrypted.getString(ref,null);
        if(value==null)throw new IOException("Kopplung fehlt");
        String[] parts=value.split("\\.",2);
        Base64.Decoder decoder=Base64.getDecoder();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,decoder.decode(parts[0])));
        cipher.updateAAD(ref.getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(decoder.decode(parts[1])),StandardCharsets.UTF_8);
    }
    boolean delete(String ref){return encrypted.edit().remove(ref).commit();}
}
