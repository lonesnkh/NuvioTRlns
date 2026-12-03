package org.nuviotrlns.phone;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.Process;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class ProviderSandbox extends Service {
    private final java.util.concurrent.ScheduledExecutorService deadline = Executors.newSingleThreadScheduledExecutor();
    private final IProviderSandbox.Stub binder = new IProviderSandbox.Stub() {
        @Override public String streams(String script, int id, String type, int season, int episode, String providerId,
                                        IProviderFetch fetcher) {
            var timeout = deadline.schedule(() -> Process.killProcess(Process.myPid()), 34, TimeUnit.SECONDS);
            try {
                return QuickNuvio.streams(ProviderSandbox.this, script, id, type, season, episode, providerId, fetcher);
            } catch (Exception unavailable) {
                String error = unavailable.getMessage();
                return error != null && (error.toLowerCase(java.util.Locale.ROOT).contains("interrupt") ||
                        error.toLowerCase(java.util.Locale.ROOT).contains("timeout"))
                        ? "{\"error\":\"timeout\"}" : "{\"error\":\"javascript\"}";
            } catch (LinkageError unavailable) {
                return "{\"error\":\"runtime\"}";
            } finally {
                timeout.cancel(false);
            }
        }
    };
    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onDestroy() {
        deadline.shutdownNow();
        super.onDestroy();
    }
}
