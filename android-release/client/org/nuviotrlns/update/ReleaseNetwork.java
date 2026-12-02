package org.nuviotrlns.update;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONObject;

final class ReleaseNetwork {
    private static final String REPOSITORY = "/lonesnkh/NuvioTRlns/releases/";

    private ReleaseNetwork() {}

    static URI https(String value) {
        URI uri = URI.create(value);
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !host.matches("[a-zA-Z0-9.-]+")
                || !host.contains(".") || host.endsWith(".") || host.endsWith(".local") || host.matches("[.0-9]+")
                || uri.getUserInfo() != null || uri.getFragment() != null || (uri.getPort() != -1 && uri.getPort() != 443))
            throw new SecurityException("Güncelleme adresi geçersiz.");
        return uri;
    }

    static boolean githubChannel(URI channel, String packageName) {
        return "github.com".equalsIgnoreCase(channel.getHost()) && channel.getRawQuery() == null
                && channel.getRawPath().equals(REPOSITORY + "latest/download/" + asset(packageName) + ".json");
    }

    static boolean permitsArtifact(URI channel, URI artifact, String packageName) {
        if (githubChannel(channel, packageName)) {
            return "github.com".equalsIgnoreCase(artifact.getHost()) && artifact.getRawQuery() == null &&
                    artifact.getRawPath().matches(REPOSITORY + "download/android-[0-9]+/" + asset(packageName) + "\\.apk");
        }
        return !"github.com".equalsIgnoreCase(channel.getHost()) && channel.getHost().equalsIgnoreCase(artifact.getHost())
                && artifact.getPath().endsWith(".apk");
    }

    private static String asset(String packageName) { return packageName.equals("org.nuviotrlns.tv") ? "tv" : "phone"; }

    static boolean releaseCdn(URI uri) {
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return host.equals("release-assets.githubusercontent.com") || host.equals("objects.githubusercontent.com");
    }

    static URI redirect(URI previous, String location, String packageName) {
        URI next = https(previous.resolve(location).toString());
        if ("github.com".equalsIgnoreCase(previous.getHost()) && releaseCdn(next)) return next;
        // The latest GitHub asset first redirects to the corresponding tagged asset.
        if (githubChannel(previous, packageName) && "github.com".equalsIgnoreCase(next.getHost())
                && next.getRawQuery() == null && next.getRawPath().matches(
                REPOSITORY + "download/android-[0-9]+/" + asset(packageName) + "\\.json")) return next;
        throw new SecurityException("Güncelleme yönlendirmesi güvenilir değil.");
    }

    static HttpURLConnection connect(URI url, boolean github, String packageName) throws IOException {
        for (int attempts = 0; attempts < 3; attempts++) {
            HttpURLConnection connection = (HttpURLConnection) https(url.toString()).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(7500);
            connection.setReadTimeout(12000);
            int result;
            try { result = connection.getResponseCode(); }
            catch (IOException e) { connection.disconnect(); throw e; }
            if (result == 200) return connection;
            String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (!github || result < 300 || result > 399 || location == null)
                throw new IOException("Güncelleme sunucusu yanıt vermedi.");
            url = redirect(url, location, packageName);
        }
        throw new IOException("Güncelleme yönlendirmesi tamamlanamadı.");
    }

    static JSONObject manifest(URI uri, String packageName) throws Exception {
        HttpURLConnection connection = connect(uri, githubChannel(uri, packageName), packageName);
        try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] block = new byte[4096];
            for (int count; (count = input.read(block)) != -1;) {
                if (output.size() + count > 16_384) throw new IOException("Güncelleme bildirimi çok büyük.");
                output.write(block, 0, count);
            }
            return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
        } finally { connection.disconnect(); }
    }
}
