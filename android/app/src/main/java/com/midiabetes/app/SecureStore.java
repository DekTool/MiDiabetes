package com.midiabetes.app;
import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Guarda credenciales cifradas con AES-GCM; la clave vive en Android Keystore y nunca sale del dispositivo. */
public class SecureStore {
    private static final String ALIAS = "mi_diabetes_key";
    private final SharedPreferences prefs;
    public SecureStore(Context c) { prefs = c.getSharedPreferences("secure", Context.MODE_PRIVATE); }
    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            return g.generateKey();
        }
        return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
    }
    public void put(String k, String v) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key());
            String enc = Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":" +
                         Base64.encodeToString(c.doFinal(v.getBytes("UTF-8")), Base64.NO_WRAP);
            prefs.edit().putString(k, enc).apply();
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    public String get(String k) {
        String s = prefs.getString(k, null); if (s == null) return null;
        try {
            String[] p = s.split(":");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), "UTF-8");
        } catch (Exception e) { return null; }
    }
    public void remove(String k) { prefs.edit().remove(k).apply(); }
    public void clear() { prefs.edit().clear().apply(); }
    public boolean hasCredentials() { return get("email") != null && get("password") != null; }
}
