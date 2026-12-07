package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SecretVault {
    private static final String STORE = "AndroidKeyStore", ALIAS = "orbit-assistant-key", AAD = "orbit.health.assistant";
    private SecretVault() { }
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("assistant", Context.MODE_PRIVATE);
    }
    static boolean exists(Context context) { return prefs(context).contains("api_key"); }
    static void clear(Context context) { prefs(context).edit().remove("api_key").apply(); }
    static boolean exists(Context context, String id) { return prefs(context).contains(preferenceKey(id)); }
    static void clear(Context context, String id) { prefs(context).edit().remove(preferenceKey(id)).apply(); }

    static void save(Context context, String value) throws GeneralSecurityException { save(context, null, value); }
    static void save(Context context, String id, String value) throws GeneralSecurityException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key());
            cipher.updateAAD(aad(id));
            byte[] plain = value.getBytes(StandardCharsets.UTF_8);
            try {
                byte[] iv = cipher.getIV(), encrypted = cipher.doFinal(plain);
                byte[] payload = Arrays.copyOf(iv, iv.length + encrypted.length);
                System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
                prefs(context).edit().putString(preferenceKey(id), Base64.encodeToString(payload, Base64.NO_WRAP)).apply();
            } finally { Arrays.fill(plain, (byte) 0); }
        } catch (RuntimeException e) { throw new GeneralSecurityException("无法保存 API Key", e); }
    }
    static String read(Context context) throws GeneralSecurityException { return read(context, null); }
    static String read(Context context, String id) throws GeneralSecurityException {
        String encoded = prefs(context).getString(preferenceKey(id), null);
        if (encoded == null) return null;
        try {
            byte[] payload = Base64.decode(encoded, Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, payload, 0, 12));
            cipher.updateAAD(aad(id));
            byte[] plain = cipher.doFinal(payload, 12, payload.length - 12);
            try { return new String(plain, StandardCharsets.UTF_8); } finally { Arrays.fill(plain, (byte) 0); }
        } catch (IllegalArgumentException e) { throw new GeneralSecurityException("无法读取 API Key", e); }
    }
    private static String preferenceKey(String id) { return id == null ? "api_key" : "api_key." + id; }
    private static byte[] aad(String id) {
        return (id == null ? AAD : AAD + "." + id).getBytes(StandardCharsets.UTF_8);
    }

    private static SecretKey key() throws GeneralSecurityException {
        try {
            KeyStore store = KeyStore.getInstance(STORE); store.load(null);
            KeyStore.Entry entry = store.getEntry(ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            return generator.generateKey();
        } catch (java.io.IOException e) { throw new GeneralSecurityException("无法打开 Android Keystore", e); }
    }
}
