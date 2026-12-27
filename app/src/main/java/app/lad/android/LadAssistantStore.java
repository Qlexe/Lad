package app.lad.android;

import android.content.*;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.time.Instant;
import java.util.UUID;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;

final class LadAssistantStore {
    private static final String ALIAS = "lad.assistant.storage.v1";
    private static final int MAX_MEMORIES = 40;
    private static volatile SecretKey cachedKey;
    private final SharedPreferences prefs;

    LadAssistantStore(Context context) {
        prefs = context.getSharedPreferences("lad_assistant_private", Context.MODE_PRIVATE);
    }

    static synchronized String secret(Context context, String field) {
        var old = context.getSharedPreferences("gemini_credentials", Context.MODE_PRIVATE);
        LadAssistantStore store = new LadAssistantStore(context);
        if (store.prefs.contains("secret." + field)) return store.read("secret." + field);
        String value = old.getString(field, "");
        if (!value.isEmpty() && store.write("secret." + field, value)) old.edit().remove(field).apply();
        return value;
    }

    static synchronized boolean setSecret(Context context, String field, String value) {
        LadAssistantStore store = new LadAssistantStore(context);
        if (!store.write("secret." + field, value)) return false;
        context.getSharedPreferences("gemini_credentials", Context.MODE_PRIVATE).edit().remove(field).apply();
        return true;
    }

    private static synchronized SecretKey encryptionKey() throws Exception {
        SecretKey existing = cachedKey;
        if (existing != null) return existing;
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        var key = ks.getKey(ALIAS, null);
        if (key instanceof SecretKey secret) {
            cachedKey = secret;
            return secret;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        SecretKey generated = generator.generateKey();
        cachedKey = generated;
        return generated;
    }

    String read(String name) {
        String encoded = prefs.getString(name, "");
        if (encoded.isEmpty()) return "";
        try {
            byte[] data = Base64.decode(encoded, Base64.NO_WRAP);
            if (data.length < 28) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), new GCMParameterSpec(128, data, 0, 12));
            cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8);
        } catch (java.security.InvalidKeyException | java.security.UnrecoverableKeyException | java.security.KeyStoreException stale) {
            cachedKey = null;
            return "";
        } catch (Exception invalid) { return ""; }
    }

    boolean write(String name, String value) {
        if (value.isEmpty()) return prefs.edit().remove(name).commit();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey());
            cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            if (iv.length != 12) return false;
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] data = java.util.Arrays.copyOf(iv, iv.length + encrypted.length);
            System.arraycopy(encrypted, 0, data, iv.length, encrypted.length);
            return prefs.edit().putString(name, Base64.encodeToString(data, Base64.NO_WRAP)).commit();
        } catch (java.security.InvalidKeyException | java.security.UnrecoverableKeyException | java.security.KeyStoreException stale) {
            cachedKey = null;
            return false;
        } catch (Exception error) { return false; }
    }

    JSONArray array(String key) {
        try { return new JSONArray(read(key)); }
        catch (JSONException invalid) { return new JSONArray(); }
    }

    boolean clearMemory() { return write("memory", ""); }

    // Never replace an unreadable collection with an empty one after a keystore error.
    JSONArray editableArray(String key) {
        if (!prefs.contains(key)) return new JSONArray();
        try { return new JSONArray(read(key)); }
        catch (JSONException invalid) { return null; }
    }

    boolean changeMemory(String id, String category, String text, String source) {
        return changeMemory(id, category, text, source, false);
    }

    boolean changeMemory(String id, String category, String text, String source, boolean shared) {
        JSONArray records = editableArray("memory");
        if (records == null || text.length() > 280) return false;
        int match = -1;
        for (int i = 0; i < records.length(); i++) {
            JSONObject entry = records.optJSONObject(i);
            if (entry == null) continue;
            if (entry.optString("id").equals(id)) match = i;
            else if (!text.isEmpty() && entry.optString("text").equalsIgnoreCase(text)) return false;
        }
        if (text.isEmpty()) {
            if (match < 0) return false;
            records.remove(match);
        } else {
            if (match < 0 && (!id.isEmpty() || records.length() >= MAX_MEMORIES)) return false;
            String time = Instant.now().toString();
            JSONObject entry = LadAssistant.object("id", match < 0 ? UUID.randomUUID().toString() : id,
                "category", category, "text", text, "source", source, "updated", time, "shared", shared,
                "created", match < 0 ? time : records.optJSONObject(match).optString("created", time));
            try { if (match < 0) records.put(entry); else records.put(match, entry); }
            catch (JSONException invalid) { return false; }
        }
        return write("memory", records.toString());
    }

    JSONArray memoryFor(String query, boolean overview) {
        return selectMemory(array("memory"), query, overview);
    }

    static JSONArray selectMemory(JSONArray records, String query, boolean overview) {
        JSONArray result = new JSONArray();
        var words = new java.util.LinkedHashSet<String>();
        for (String word : query.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (word.length() >= 4) words.add(word.substring(0, Math.min(6, word.length())));
            if (words.size() == 96) break;
        }
        record Hit(int score, String updated, JSONObject value) {}
        var hits = new java.util.ArrayList<Hit>();
        for (int i = records.length() - 1; i >= 0; i--) {
            JSONObject entry = records.optJSONObject(i);
            if (entry == null || !Boolean.TRUE.equals(entry.opt("shared"))) continue;
            String text = entry.optString("text").trim(), category = entry.optString("category");
            if (text.isEmpty() || text.length() > 280 || !java.util.Arrays.asList(LadAssistant.CATEGORIES).contains(category)) continue;
            String target = (category + " " + text).toLowerCase(java.util.Locale.ROOT);
            int score = 0;
            for (String word : words) if (target.contains(word)) score++;
            if (overview || score > 0) hits.add(new Hit(score, entry.optString("updated"),
                LadAssistant.object("category", category, "text", text)));
        }
        hits.sort(java.util.Comparator.comparingInt(Hit::score).thenComparing(Hit::updated).reversed());
        int budget = 1000;
        for (Hit hit : hits) {
            int cost = hit.value().toString().length() + 2;
            if (cost > budget) continue;
            result.put(hit.value());
            budget -= cost;
            if (result.length() == 4) break;
        }
        return result;
    }
}

