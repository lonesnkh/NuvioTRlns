package org.nuviotrlns.phone;

import org.json.JSONArray;
import org.mozilla.javascript.BaseFunction;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.ContextFactory;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

/** CommonJS provider contract. The host accepts only approved bundles and supplies a restricted fetch. */
final class NuvioScript {
    static final int MAX_SOURCE = 128 * 1024;
    private static final int MAX_RESULT = 48 * 1024;
    private static final int MAX_REQUESTS = 4;
    interface Fetch { String get(String url) throws Exception; }

    private NuvioScript() {}

    static JSONArray streams(String script, int tmdb, String kind, int season, int episode, Fetch fetch) throws Exception {
        return streams(script, tmdb, kind, season, episode, fetch, false);
    }

    static JSONArray streams(String script, int tmdb, String kind, int season, int episode, Fetch fetch,
                             boolean useNativeId) throws Exception {
        if (script == null || script.isEmpty() || script.length() > MAX_SOURCE || tmdb < 1 ||
                (!"movie".equals(kind) && !"tv".equals(kind)) || ("tv".equals(kind) && (season < 0 || episode < 1))) {
            return new JSONArray();
        }
        long deadline = System.nanoTime() + 5_000_000_000L;
        String[] result = {null};
        ContextFactory factory = new ContextFactory() {
            private int remaining = 1_000_000;
            @Override protected Context makeContext() {
                Context context = super.makeContext();
                context.setInterpretedMode(true);
                context.setLanguageVersion(Context.VERSION_ES6);
                context.setMaximumInterpreterStackDepth(48);
                context.setInstructionObserverThreshold(4_000);
                context.setClassShutter(name -> false);
                return context;
            }
            @Override protected void observeInstructionCount(Context context, int count) {
                remaining -= count;
                if (remaining <= 0 || System.nanoTime() > deadline || Thread.currentThread().isInterrupted()) throw new ScriptLimit();
            }
        };
        try {
            factory.call(context -> {
                ScriptableObject scope = context.initSafeStandardObjects();
                scope.defineProperty("__read", new BaseFunction() {
                    private int requests;
                    @Override public Object call(Context cx, Scriptable sc, Scriptable receiver, Object[] args) {
                        if (++requests > MAX_REQUESTS || System.nanoTime() > deadline) throw new ScriptLimit();
                        if (args.length != 1 || !(args[0] instanceof CharSequence url) || url.length() > 1500) return null;
                        try { return fetch.get(url.toString()); }
                        catch (Exception ignored) { return null; }
                    }
                }, ScriptableObject.READONLY | ScriptableObject.PERMANENT);
                scope.defineProperty("__save", new BaseFunction() {
                    @Override public Object call(Context cx, Scriptable sc, Scriptable receiver, Object[] args) {
                        if (args.length == 1 && args[0] instanceof CharSequence value && value.length() <= MAX_RESULT) {
                            result[0] = value.toString();
                        }
                        return null;
                    }
                }, ScriptableObject.READONLY | ScriptableObject.PERMANENT);
                context.evaluateString(scope, """
                        var module = {exports:{}}; var exports = module.exports;
                        var console = {log:function(){}, warn:function(){}, error:function(){}};
                        var fetch = function(url, options) {
                          if (typeof url !== 'string' || (options &&
                              ((options.method && options.method !== 'GET') || options.headers || options.body)))
                            return Promise.reject(new Error('Unsupported request'));
                          var body = __read(url);
                          return Promise.resolve({ok: body !== null, status: body === null ? 404 : 200,
                            text: function(){ return Promise.resolve(body || ''); },
                            json: function(){ return Promise.resolve().then(function(){ return JSON.parse(body); }); }});
                        };
                        """, "provider-host", 1, null);
                scope.defineProperty("__media", useNativeId ? Integer.toString(tmdb) : tmdb, ScriptableObject.READONLY);
                scope.defineProperty("__kind", kind, ScriptableObject.READONLY);
                scope.defineProperty("__season", season, ScriptableObject.READONLY);
                scope.defineProperty("__episode", episode, ScriptableObject.READONLY);
                context.evaluateString(scope, script, "provider", 1, null);
                context.evaluateString(scope, """
                        var provide = module.exports.getStreams || module.exports.default || globalThis.getStreams;
                        Promise.resolve(provide(__media, __kind, __season, __episode)).then(
                          function(rows){ if (Array.isArray(rows)) __save(JSON.stringify(rows.slice(0,24))); },
                          function(){});
                        """, "provider-call", 1, null);
                context.processMicrotasks();
                return null;
            });
        } catch (RuntimeException | ScriptLimit unavailable) {
            return new JSONArray();
        }
        return result[0] == null ? new JSONArray() : new JSONArray(result[0]);
    }

    private static final class ScriptLimit extends Error {}
}
