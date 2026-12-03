package org.nuviotrlns.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.concurrent.Executors;

final class CatalogArtwork {
    private static final int MAX_BYTES = 1536 * 1024;
    private final java.util.concurrent.ExecutorService images = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> cache = new LruCache<>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String path, Bitmap image) { return image.getByteCount(); }
    };

    static boolean allowed(String address) {
        return address != null && address.matches("https://image\\.tmdb\\.org/t/p/(?:w342|w780)/[A-Za-z0-9_~-]{1,100}\\.(?:jpg|png|webp)");
    }

    void bind(ImageView view, String address) {
        if (!allowed(address) || address.equals(view.getTag()) || images.isShutdown()) return;
        view.setTag(address);
        Bitmap known = cache.get(address);
        if (known != null) { view.setImageBitmap(known); return; }
        images.execute(() -> {
            Bitmap artwork = read(address);
            if (artwork == null) return;
            cache.put(address, artwork);
            view.post(() -> {
                if (view.isAttachedToWindow() && address.equals(view.getTag())) view.setImageBitmap(artwork);
            });
        });
    }

    private static Bitmap read(String address) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(address).toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(4500);
            connection.setReadTimeout(5000);
            if (connection.getResponseCode() != 200 || connection.getContentLength() > MAX_BYTES ||
                    connection.getContentType() == null || !connection.getContentType().startsWith("image/")) return null;
            try (var in = connection.getInputStream(); var out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int count; (count = in.read(buffer)) != -1; ) {
                    if (out.size() + count > MAX_BYTES) return null;
                    out.write(buffer, 0, count);
                }
                byte[] data = out.toByteArray();
                var options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, options);
                if (options.outWidth <= 0 || options.outWidth > 1600 || options.outHeight <= 0 || options.outHeight > 2000) return null;
                options.inJustDecodeBounds = false;
                return BitmapFactory.decodeByteArray(data, 0, data.length, options);
            }
        } catch (Exception unavailable) { return null; }
        finally { if (connection != null) connection.disconnect(); }
    }

    void close() { images.shutdownNow(); cache.evictAll(); }
}
