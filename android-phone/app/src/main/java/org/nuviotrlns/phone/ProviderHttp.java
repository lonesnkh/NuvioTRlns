package org.nuviotrlns.phone;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONObject;

/** HTTP broker for the unprivileged provider process. Each connection uses validated DNS addresses. */
final class ProviderHttp {
    static final int MAX_BODY = ProviderParcel.HTTP;
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .dns(ProviderHttp::publicDns).followRedirects(false).followSslRedirects(false)
            .proxy(java.net.Proxy.NO_PROXY).retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS).build();
    private static final OkHttpClient REPOSITORY = CLIENT.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS).build();
    private static final Set<String> HEADERS = new HashSet<>(Arrays.asList("accept", "accept-language", "content-type",
            "user-agent", "range", "if-none-match", "if-modified-since", "x-requested-with"));
    private static final Set<String> METHODS = new HashSet<>(Arrays.asList("GET", "HEAD", "POST"));
    private static final Set<String> RESPONSE_HEADERS = new HashSet<>(Arrays.asList("content-type", "content-length",
            "content-range", "accept-ranges", "cache-control", "last-modified", "etag", "location"));

    private ProviderHttp() {}

    record Asset(URI url, String text) {}
    static final class ResponseLimit extends IOException {
        final int observed, limit;
        ResponseLimit(int observed, int limit) { this.observed = observed; this.limit = limit; }
    }
    static final class PrivateAddress extends UnknownHostException {}

    static Asset repositoryAsset(URI family, URI uri, int maxBytes) throws Exception {
        return repositoryAsset(family, uri, maxBytes, null);
    }

    static Asset repositoryAsset(URI family, URI uri, int maxBytes, ProviderSearchControl control) throws Exception {
        URI target = allowed(family, uri.toString());
        long end = System.nanoTime() + 12_000_000_000L;
        for (int hop = 0; hop <= 3; hop++) {
            var call = REPOSITORY.newCall(new Request.Builder().url(target.toString()).get().build());
            long budget = end - System.nanoTime();
            if (budget <= 0) throw new java.net.SocketTimeoutException();
            call.timeout().timeout(budget, TimeUnit.NANOSECONDS);
            if (control != null) control.track(call);
            try (Response response = call.execute()) {
                if (response.isRedirect()) {
                    if (hop == 3) throw new IOException("Çok fazla depo yönlendirmesi.");
                    target = redirect(family, target, response.header("Location"));
                    continue;
                }
                if (!response.isSuccessful()) throw new HttpJson.Rejected(response.code());
                return new Asset(target, new String(body(response, maxBytes), StandardCharsets.UTF_8));
            } finally { if (control != null) control.untrack(call); }
        }
        throw new IOException("Depo yönlendirmesi tamamlanamadı.");
    }

    static URI redirect(URI family, URI source, String location) throws IOException {
        try {
            if (location == null || location.trim().isEmpty()) throw new IllegalArgumentException();
            URI target = allowed(family, source.resolve(location).toString());
            if ("manifest.json".equals(target.getPath().substring(target.getPath().lastIndexOf('/') + 1)) &&
                    org.nuviotrlns.repos.RepoList.restricted(target.toString(), family.toString())) throw new IllegalArgumentException();
            return target;
        } catch (IllegalArgumentException e) {
            throw new IOException("Depo güvenli olmayan bir adrese yönlendirildi.");
        }
    }

    static URI allowed(URI family, String raw) {
        if (raw.length() > 1600) throw new IllegalArgumentException();
        URI url = EndpointPolicy.https(raw);
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if (EndpointPolicy.origin(url).equals(family) || host.endsWith(".localhost") || host.endsWith(".internal") ||
                host.equals("izlelan.com") || host.endsWith(".izlelan.com") ||
                host.endsWith(".supabase.co") || host.endsWith(".supabase.com") ||
                url.getRawPath().matches("(?i)/(?:family|p|auth)(?:/.*)?")) throw new IllegalArgumentException();
        return url;
    }

    static List<InetAddress> publicDns(String host) throws UnknownHostException {
        List<InetAddress> addresses = Dns.SYSTEM.lookup(host);
        for (InetAddress address : addresses) if (!publicAddress(address)) throw new PrivateAddress();
        return addresses;
    }

    static boolean publicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress() ||
                address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] bytes = address.getAddress();
        int first = bytes[0] & 255, second = bytes[1] & 255, third = bytes[2] & 255;
        if (bytes.length == 16) {
            return (first & 0xe0) == 0x20 && !(first == 0x20 && second == 0x02) &&
                    !(first == 0x20 && second == 0x01 && (third == 0x0d || third == 0));
        }
        return first != 0 && first < 224 && !(first == 100 && second >= 64 && second <= 127) &&
                !(first == 192 && second == 0 && (third == 0 || third == 2)) &&
                !(first == 198 && (second == 18 || second == 19 || (second == 51 && third == 100))) &&
                !(first == 203 && second == 0 && third == 113);
    }

    static String request(URI family, String raw, String method, String headerJson, String bodyJson, boolean redirects) throws Exception {
        return request(family, raw, method, headerJson, bodyJson, redirects, null);
    }

    static String request(URI family, String raw, String method, String headerJson, String bodyJson,
                          boolean redirects, ProviderSearchControl control) throws Exception {
        if (!METHODS.contains(method) || headerJson.length() > 4096 || bodyJson.length() > 20_000) throw new IllegalArgumentException();
        URI current = allowed(family, raw);
        JSONObject headers = new JSONObject(headerJson);
        RequestBody body = null;
        if ("POST".equals(method)) {
            JSONObject payload = new JSONObject(bodyJson);
            String value = payload.optString("value");
            byte[] bytes = "base64".equals(payload.optString("kind")) ? Base64.getDecoder().decode(value) :
                    value.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 12 * 1024) throw new IllegalArgumentException();
            body = RequestBody.create(bytes, null);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos("HEAD".equals(method) ? 7 : 12);
        for (int hop = 0; hop <= 2; hop++) {
            Request.Builder request = new Request.Builder().url(current.toString()).method(method, body);
            for (var keys = headers.keys(); keys.hasNext(); ) {
                String name = keys.next(), value = headers.optString(name);
                if (!HEADERS.contains(name.toLowerCase(Locale.ROOT)) || value.length() > 512 ||
                        value.chars().anyMatch(c -> c < 32 || c >= 127)) continue;
                request.header(name, value);
            }
            okhttp3.Call call = CLIENT.newCall(request.build());
            long budget = deadline - System.nanoTime();
            if (budget <= 0) throw new java.net.SocketTimeoutException();
            call.timeout().timeout(budget, TimeUnit.NANOSECONDS);
            if (control != null) control.track(call);
            try (Response response = call.execute()) {
                String location = response.header("Location");
                if (redirects && response.isRedirect() && location != null) {
                    if (hop == 2 || !("GET".equals(method) || "HEAD".equals(method)))
                        throw new IOException("Provider redirect denied");
                    current = allowed(family, current.resolve(location).toString());
                    continue;
                }
                byte[] bytes;
                try { bytes = body(response, response.isSuccessful() ? MAX_BODY : 8 * 1024); }
                catch (ResponseLimit oversized) {
                    if (response.isSuccessful()) throw oversized;
                    bytes = new byte[0];
                }
                JSONObject returned = new JSONObject();
                for (String name : RESPONSE_HEADERS) {
                    String value = response.header(name);
                    if (value != null && value.length() < 1024) returned.put(name, value);
                }
                return new JSONObject().put("ok", response.isSuccessful()).put("status", response.code())
                        .put("statusText", response.message()).put("url", current.toString()).put("headers", returned)
                        .put("bodyBase64", Base64.getUrlEncoder().encodeToString(bytes)).toString();
            } finally { if (control != null) control.untrack(call); }
        }
        throw new IOException("Provider redirect denied");
    }

    private static byte[] body(Response response, int maxBytes) throws IOException {
        if (response.body() == null) return new byte[0];
        try (InputStream in = response.body().byteStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int count; (count = in.read(buffer)) != -1; ) {
                if (out.size() + count > maxBytes) throw new ResponseLimit(out.size() + count, maxBytes);
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }
}
