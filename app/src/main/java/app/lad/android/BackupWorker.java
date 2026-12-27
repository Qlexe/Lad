package app.lad.android;

import android.content.Context;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.tasks.Tasks;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;
import android.util.Base64;

public final class BackupWorker extends Worker {
    private static final Object SAVE_LOCK = new Object();
    private static final String WORK = "lad-drive-daily";
    static final String ENABLED = "driveBackup";
    static final String JOURNAL = "journalBackup";
    static final String LAST = "lastBackup";
    static final String NEEDS_ACCESS = "backupReconnect";

    public BackupWorker(Context context, WorkerParameters parameters) {
        super(context, parameters);
    }

    static void schedule(Context context, boolean enabled) {
        WorkManager manager = WorkManager.getInstance(context);
        if (!enabled) {
            manager.cancelUniqueWork(WORK);
            return;
        }
        PeriodicWorkRequest work = new PeriodicWorkRequest.Builder(BackupWorker.class, 24, TimeUnit.HOURS)
            .setInitialDelay(24, TimeUnit.HOURS)
            .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build();
        manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, work);
    }

    static void save(LadData store, GoogleApi api, boolean manual) throws Exception {
        synchronized (SAVE_LOCK) {
            if (!manual && !store.local.getBoolean(ENABLED, false)) return;
            JSONObject snapshot = store.read();
            if (!store.local.getBoolean(JOURNAL, true)) {
                LadData.put(snapshot, "journal", new JSONObject());
                LadData.put(snapshot, "journalExcluded", true);
            }
            if (!snapshot.optBoolean("journalExcluded")) {
                var journal = new JournalStore(store.context);
                journal.migrate(snapshot);
                journal.snapshot(snapshot);
                if (store.local.getBoolean("journalMedia",false)) JournalMedia.upload(store,api,snapshot);
            }
            LadDatabase.get(store.context).exportExtras(snapshot);
            String body = snapshot.toString();
            String digest = Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(body.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
            if (!manual && digest.equals(store.local.getString("backupDigest", ""))) return;
            if (!manual && snapshot.getJSONArray("habits").length() == 0
                && snapshot.getJSONObject("journal").length() == 0
                && (snapshot.optJSONObject("categories") == null || snapshot.optJSONObject("categories").length() == 0)
                && (snapshot.optJSONArray("focusSessions") == null || snapshot.optJSONArray("focusSessions").length() == 0)
                && !LadDatabase.hasExtras(snapshot)
                && store.local.getLong(LAST, 0) == 0) return;
            api.saveBackup(store.deviceId(), body);
            store.local.edit().putString("backupDigest", digest)
                .putLong(LAST, System.currentTimeMillis()).putBoolean(NEEDS_ACCESS, false).commit();
        }
    }

    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        LadData store = new LadData(context);
        if (!store.local.getBoolean(ENABLED, false)) return Result.success();
        try {
            var access = Tasks.await(Identity.getAuthorizationClient(context)
                .authorize(GoogleApi.request(GoogleApi.DRIVE)), 25, TimeUnit.SECONDS);
            if (access.hasResolution() || access.getAccessToken() == null) {
                store.local.edit().putBoolean(NEEDS_ACCESS, true).apply();
                return Result.success();
            }
            save(store, new GoogleApi(access.getAccessToken()), false);
            return Result.success();
        } catch (GoogleApi.HttpError error) {
            if (error.code == 401 || error.code == 403) {
                store.local.edit().putBoolean(NEEDS_ACCESS, true).apply();
                return Result.success();
            }
            return getRunAttemptCount() < 3 ? Result.retry() : Result.failure();
        } catch (Exception error) {
            return getRunAttemptCount() < 3 ? Result.retry() : Result.failure();
        }
    }
}
