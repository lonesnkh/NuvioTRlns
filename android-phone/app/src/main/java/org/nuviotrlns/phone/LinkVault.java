package org.nuviotrlns.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class LinkVault {
    private static final String ALIAS = "family-link-v1";
    private final SharedPreferences prefs;

    LinkVault(Context context) { prefs = context.getSharedPreferences("family", Context.MODE_PRIVATE); }

    private SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        if (!create) throw new IllegalStateException();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    void write(String link) throws Exception { write("link", link); }
    String read() { return read("link"); }

    synchronized void write(String slot, String value) throws Exception {
        commit(prefs.edit().putString(slot, encrypt(value)));
    }

    synchronized void writeFamily(String link, String sync) throws Exception {
        commit(prefs.edit().putString("link", encrypt(link)).putString("sync", encrypt(sync)));
    }

    private String encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        Base64.Encoder base64 = Base64.getEncoder();
        return base64.encodeToString(cipher.getIV()) + ":"
                + base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static void commit(SharedPreferences.Editor editor) {
        if (!editor.commit()) throw new IllegalStateException("Aile verisi kaydedilemedi.");
    }

    synchronized String read(String slot) {
        String stored = prefs.getString(slot, "");
        if (stored.isEmpty()) return "";
        try {
            String[] parts = stored.split(":", 2);
            Base64.Decoder base64 = Base64.getDecoder();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, base64.decode(parts[0])));
            return new String(cipher.doFinal(base64.decode(parts[1])), StandardCharsets.UTF_8);
        } catch (Exception e) { prefs.edit().remove(slot).apply(); return ""; }
    }

    void clear() { prefs.edit().remove("link").remove("sync").apply(); }
}
