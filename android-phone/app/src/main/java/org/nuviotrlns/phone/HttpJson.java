package org.nuviotrlns.phone;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class HttpJson {
    private HttpJson() {}

    static final class Rejected extends IOException {
        final int status;
        Rejected(int status) {
            super(status == 403 || status == 404 ? "Erişim doğrulanamadı." : "Sunucu isteği başarısız (" + status + ").");
            this.status = status;
        }
    }

    static HttpURLConnection open(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) EndpointPolicy.https(uri.toString()).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(7500);
        connection.setReadTimeout(12000);
        return connection;
    }

    static JSONObject request(URI uri, JSONObject body, Map<String, String> headers) throws Exception {
        HttpURLConnection connection = open(uri);
        try {
            connection.setRequestProperty("Accept", "application/json");
            headers.forEach(connection::setRequestProperty);
            if (body != null) {
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setRequestMethod("POST");
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(payload.length);
                try (OutputStream output = connection.getOutputStream()) { output.write(payload); }
            }
            int status = connection.getResponseCode();
            if (status != 200) throw new Rejected(status);
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    if (output.size() + count > 512 * 1024) throw new IOException("Sunucu yanıtı çok büyük.");
                    output.write(buffer, 0, count);
                }
                return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally { connection.disconnect(); }
    }
}
