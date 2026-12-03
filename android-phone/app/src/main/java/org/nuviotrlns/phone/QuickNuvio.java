package org.nuviotrlns.phone;

import android.content.Context;
import com.dokar.quickjs.QuickJs;
import com.dokar.quickjs.binding.FunctionBinding;
import com.dokar.quickjs.binding.AsyncFunctionBinding;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import kotlinx.coroutines.BuildersKt;
import kotlinx.coroutines.Dispatchers;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

final class QuickNuvio {
    private static final String ASSET = "nuvio-polyfill.js";
    private static final String CRYPTO_JS = "META-INF/resources/webjars/crypto-js/4.2.0/crypto-js.js";
    private static final int EVALUATION_MS = 8000;
    private static volatile String polyfill;
    private static volatile String crypto;

    private QuickNuvio() {}

    static String streams(Context context, String script, int id, String type, int season, int episode,
                          String providerId, IProviderFetch broker) throws Exception {
        boolean episodic = type.equals("tv") || type.equals("series");
        if (script == null || script.isEmpty() || script.length() > ProviderParcel.SCRIPT || id < 1 ||
                (!type.equals("movie") && !episodic) || (episodic && (season < 0 || episode < 1))) return "[]";
        if (polyfill == null) polyfill = read(context.getAssets().open(ASSET));
        if (crypto == null) crypto = read(QuickNuvio.class.getClassLoader().getResourceAsStream(CRYPTO_JS));
        String[] result = {"{\"error\":\"contract\"}"};
        try (QuickJs js = QuickJs.Companion.create(Dispatchers.getIO())) {
            js.setMemoryLimit(32L * 1024 * 1024);
            js.setMaxStackSize(256L * 1024);
            js.setEvaluationTimeoutMillis(EVALUATION_MS);
            Dom dom = new Dom();
            dom.bind(js);
            bind(js, "__get_scraper_id", args -> providerId);
            bind(js, "__get_scraper_settings", args -> "{}");
            bind(js, "__get_tmdb_api_key", args -> "");
            bind(js, "__parse_url", args -> url(string(args, 0)));
            bind(js, "__capture_result", args -> {
                String rows = string(args, 0);
                int size = rows.getBytes(StandardCharsets.UTF_8).length;
                result[0] = size <= ProviderParcel.RESULT ? rows :
                        "{\"error\":\"result-size\",\"observed\":" + size + ",\"limit\":" + ProviderParcel.RESULT + "}";
                return null;
            });
            bind(js, "__decode_fetch_text", args -> new String(java.util.Base64.getDecoder()
                    .decode(string(args, 0).replace('-', '+').replace('_', '/')), StandardCharsets.UTF_8));
            // Upstream Nuvio Mobile's timer shim uses a suspendable host delay.
            // A provider can neither create an unbounded interval nor extend the VM budget.
            var timerCalls = new java.util.concurrent.atomic.AtomicInteger();
            var timerMillis = new java.util.concurrent.atomic.AtomicLong();
            js.defineBinding("__plugin_sleep", (AsyncFunctionBinding<Boolean>) (args, continuation) -> {
                long delay = args.length > 0 && args[0] instanceof Number value ? value.longValue() : 0;
                if (delay < 0 || delay > EVALUATION_MS || timerCalls.incrementAndGet() > 32 ||
                        timerMillis.addAndGet(delay) > EVALUATION_MS) {
                    throw new IllegalArgumentException("Provider timer limit");
                }
                // Kotlin Unit has no QuickJS value mapping. Resolve the JS promise with a primitive.
                Object delayed = kotlinx.coroutines.DelayKt.delay(delay, new kotlin.coroutines.Continuation<kotlin.Unit>() {
                    @Override public kotlin.coroutines.CoroutineContext getContext() { return continuation.getContext(); }

                    @Override public void resumeWith(Object result) {
                        try { kotlin.ResultKt.throwOnFailure(result); }
                        catch (Throwable failure) { continuation.resumeWith(result); return; }
                        continuation.resumeWith(Boolean.TRUE);
                    }
                });
                return delayed == kotlin.coroutines.intrinsics.IntrinsicsKt.getCOROUTINE_SUSPENDED() ? delayed : Boolean.TRUE;
            });
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            var transfer = new java.util.concurrent.atomic.AtomicBoolean();
            var networkSlots = new java.util.concurrent.Semaphore(2);
            js.defineBinding("__native_fetch", (AsyncFunctionBinding<String>) (args, continuation) -> {
                    if (calls.incrementAndGet() <= 12) {
                        boolean acquired = false;
                        try {
                            networkSlots.acquire();
                            acquired = true;
                            String kind = string(args, 3);
                            String body = new JSONObject().put("kind", kind).put("value", string(args, 4)).toString();
                            return ProviderParcel.read(broker.request(string(args, 0), string(args, 1), string(args, 2),
                                    body, String.valueOf(args.length > 5 && Boolean.TRUE.equals(args[5]))), ProviderParcel.WIRE);
                        } catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
                        catch (Exception ignored) { transfer.set(true); }
                        finally { if (acquired) networkSlots.release(); }
                    }
                    return "{\"ok\":false,\"status\":0,\"statusText\":\"Network request failed\",\"headers\":{},\"body\":\"\",\"bodyBase64\":\"\"}";
            });
            evaluate(js, "globalThis.console = {log(){},warn(){},error(){},info(){},debug(){}};", "console.js");
            evaluate(js, polyfill, "nuvio-polyfill.js");
            evaluate(js, crypto, "crypto-js.js");
            evaluate(js, """
                    globalThis.Headers = class {
                      constructor(init) {
                        this.values = Object.create(null);
                        if (init instanceof Headers) init = init.values;
                        for (const [k,v] of Array.isArray(init) ? init : Object.entries(init || {})) this.append(k,v);
                      }
                      append(k,v) { k=String(k).toLowerCase(); this.values[k]=this.values[k] ? this.values[k]+', '+v : String(v); }
                      set(k,v) { this.values[String(k).toLowerCase()] = String(v); }
                      get(k) { return this.values[String(k).toLowerCase()] ?? null; }
                      has(k) { return this.get(k) !== null; }
                      delete(k) { delete this.values[String(k).toLowerCase()]; }
                      entries() { return Object.entries(this.values)[Symbol.iterator](); }
                      [Symbol.iterator]() { return this.entries(); }
                      forEach(fn) { for (const [k,v] of this) fn(v,k,this); }
                    };
                    """, "headers.js");
            String args = JSONObject.quote(Integer.toString(id)) + "," + JSONObject.quote(type) + "," +
                    (season < 0 ? "null" : season) + "," + (episode < 0 ? "null" : episode);
            evaluate(js, """
                    (async function() {
                      const module = {exports:{}};
                      const exports = module.exports;
                      try {
                    """ + script + "\n" + """
                        const exported = module.exports;
                        const receiver = exported?.default?.getStreams ? exported.default : exported;
                        const entry = receiver?.getStreams || exported?.default ||
                          (typeof exported === 'function' ? exported : null) ||
                          (typeof getStreams === 'function' ? getStreams : null);
                        if (typeof entry !== 'function') { __capture_result('{"error":"contract"}'); return; }
                        const result = await entry.call(receiver,
                    """ + args + """
                        );
                        const rows = Array.isArray(result) ? result : result?.streams ?? result?.sources;
                        __capture_result(Array.isArray(rows) ? JSON.stringify(rows.slice(0,64)) : '{"error":"shape"}');
                      } catch (_) { __capture_result('{"error":"javascript"}'); }
                    })();
                    """, "provider.js");
            if (result[0].equals("[]") || result[0].equals("{\"error\":\"javascript\"}")) {
                if (transfer.get()) return "{\"error\":\"ipc\"}";
                if (dom.oversized > 0) return "{\"error\":\"dom-size\",\"observed\":" + dom.oversized +
                        ",\"limit\":" + Dom.MAX_DOCUMENT + "}";
                if (calls.get() > 12) return "{\"error\":\"request-budget\"}";
            }
        }
        return result[0];
    }

    private static Object evaluate(QuickJs js, String source, String name) throws InterruptedException {
        return BuildersKt.runBlocking(Dispatchers.getIO(), (scope, done) -> js.evaluateInternal(source, name, false, done));
    }

    private static <T> void bind(QuickJs js, String name, FunctionBinding<T> binding) {
        js.defineBinding(name, binding);
    }

    private static String read(InputStream input) throws Exception {
        if (input == null) throw new IllegalStateException("Provider runtime asset unavailable");
        try (input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) != -1; ) {
                if (out.size() + n > 512 * 1024) throw new IllegalStateException("Provider runtime asset too large");
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String string(Object[] args, int i) {
        return args.length > i && args[i] instanceof String value ? value : "";
    }

    private static String url(String raw) {
        try {
            URI uri = URI.create(raw);
            return new JSONObject().put("protocol", uri.getScheme() + ":").put("host", uri.getRawAuthority())
                    .put("hostname", uri.getHost()).put("port", uri.getPort() == -1 ? "" : Integer.toString(uri.getPort()))
                    .put("pathname", uri.getRawPath()).put("search", uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery())
                    .put("hash", uri.getRawFragment() == null ? "" : "#" + uri.getRawFragment()).toString();
        } catch (Exception invalid) { return "{}"; }
    }

    private static final class Dom {
        private static final int MAX_DOCUMENT = 512 * 1024;
        private final Map<String, Element> elements = new HashMap<>();
        private int documents, next, oversized, documentChars;

        void bind(QuickJs js) {
            QuickNuvio.bind(js, "__cheerio_load", args -> {
                String html = string(args, 0);
                if (html.length() > MAX_DOCUMENT || documentChars + html.length() > 1024 * 1024) {
                    oversized = html.length();
                    return "__NONE__";
                }
                if (documents++ >= 6) return "__NONE__";
                documentChars += html.length();
                return add(Jsoup.parse(html));
            });
            QuickNuvio.bind(js, "__cheerio_select", args -> select(string(args, 0), string(args, 1)));
            QuickNuvio.bind(js, "__cheerio_find", args -> select(string(args, 1), string(args, 2)));
            QuickNuvio.bind(js, "__cheerio_html", args -> {
                Element node = elements.get(string(args, 1).isEmpty() ? string(args, 0) : string(args, 1));
                return node == null ? "" : node.html();
            });
            QuickNuvio.bind(js, "__cheerio_inner_html", args -> {
                Element node = elements.get(string(args, 1));
                return node == null ? "" : node.html();
            });
            QuickNuvio.bind(js, "__cheerio_text", args -> {
                StringBuilder result = new StringBuilder();
                for (String id : string(args, 1).split(",")) {
                    Element node = elements.get(id);
                    if (node != null && result.length() < 64 * 1024) {
                        if (result.length() > 0) result.append(' ');
                        result.append(node.text());
                    }
                }
                return result.toString();
            });
            QuickNuvio.bind(js, "__cheerio_attr", args -> {
                Element node = elements.get(string(args, 1));
                String name = string(args, 2);
                return node == null || !node.hasAttr(name) ? "__UNDEFINED__" : node.attr(name);
            });
            QuickNuvio.bind(js, "__cheerio_next", args -> neighbor(string(args, 1), true));
            QuickNuvio.bind(js, "__cheerio_prev", args -> neighbor(string(args, 1), false));
        }

        private String select(String id, String selector) {
            JSONArray result = new JSONArray();
            Element node = elements.get(id);
            if (node != null && !selector.isEmpty() && selector.length() <= 200) {
                try {
                    for (Element element : node.select(selector.replaceAll(":contains\\([\\\"'](.*?)[\\\"']\\)", ":contains($1)"))) {
                        if (result.length() >= 80 || elements.size() >= 600) break;
                        result.put(add(element));
                    }
                } catch (IllegalArgumentException ignored) { }
            }
            return result.toString();
        }

        private String add(Element element) {
            if (element == null || elements.size() >= 600) return "__NONE__";
            String id = Integer.toString(++next);
            elements.put(id, element);
            return id;
        }

        private String neighbor(String id, boolean forward) {
            Element node = elements.get(id);
            return node == null ? "__NONE__" : add(forward ? node.nextElementSibling() : node.previousElementSibling());
        }
    }
}
