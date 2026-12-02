package org.nuviotrlns.phone;

import java.net.URI;
import java.util.Locale;

final class EndpointPolicy {
    private EndpointPolicy() {}

    static URI https(String value) {
        URI uri = URI.create(value);
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !host.matches("[a-zA-Z0-9.-]+")
                || !host.contains(".") || host.endsWith(".") || host.endsWith(".local")
                || host.matches("[.0-9]+") || uri.getUserInfo() != null || uri.getFragment() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) {
            throw new IllegalArgumentException("HTTPS adresi geçersiz.");
        }
        return uri;
    }

    static URI origin(URI uri) {
        return URI.create("https://" + uri.getHost().toLowerCase(Locale.ROOT));
    }

    static URI workerOrigin(String value) {
        URI uri = https(value.trim());
        if (!uri.getHost().matches("[a-zA-Z0-9-]+\\.[a-zA-Z0-9-]+\\.workers\\.dev")
                || uri.getRawQuery() != null || (!uri.getPath().isEmpty() && !uri.getPath().equals("/"))) {
            throw new IllegalArgumentException("Aile sunucusunun workers.dev adresi gerekli.");
        }
        return origin(uri);
    }

    static URI familyAddon(URI worker, String value) {
        URI uri = https(value);
        if (!worker.equals(origin(uri)) || uri.getRawQuery() != null
                || !uri.getRawPath().matches("/p/[A-Za-z0-9_-]{43}/addon/manifest\\.json")) {
            throw new IllegalArgumentException("Aile eklentisi adresi doğrulanamadı.");
        }
        return uri;
    }

    static boolean isMediaId(String value, boolean episodes) {
        String identity = "(?:tmdb:[1-9][0-9]{0,9}|tt[0-9]{7,12})";
        return value.matches(episodes ? identity + ":[0-9]{1,3}:[1-9][0-9]{0,3}" : identity);
    }
}
