package org.nuviotrlns.phone;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

public final class ProviderSandbox extends Service {
    private final IProviderSandbox.Stub binder = new IProviderSandbox.Stub() {
        @Override public String streams(String script, int id, String type, int season, int episode, IProviderFetch fetcher) {
            try {
                return NuvioScript.streams(script, id, type, season, episode, fetcher::get, true).toString();
            } catch (Exception | LinkageError unavailable) {
                return "[]";
            }
        }
    };
    @Override public IBinder onBind(Intent intent) { return binder; }
}
