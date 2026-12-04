package org.nuviotrlns.phone;

import android.os.ParcelFileDescriptor;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** A complete, bounded frame travels over the pipe; Binder carries only its descriptor. */
final class ProviderParcel {
    static final int SCRIPT = 384 * 1024;
    static final int HTTP = 1024 * 1024;
    static final int WIRE = HTTP * 4 / 3 + 32 * 1024;
    static final int RESULT = 256 * 1024;
    private static final ThreadPoolExecutor WRITERS = new ThreadPoolExecutor(
            12, 12, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(24));

    private ProviderParcel() {}

    static ParcelFileDescriptor write(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > WIRE) return null;
        ParcelFileDescriptor[] pipe;
        try { pipe = ParcelFileDescriptor.createPipe(); }
        catch (IOException failure) { return null; }
        try {
            WRITERS.execute(() -> {
                try (DataOutputStream output = new DataOutputStream(
                        new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]))) {
                    output.writeInt(bytes.length);
                    output.write(bytes);
                } catch (IOException disconnected) { }
            });
            return pipe[0];
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            for (ParcelFileDescriptor end : pipe) {
                try { end.close(); } catch (IOException ignored) { }
            }
            return null;
        }
    }

    static String read(ParcelFileDescriptor descriptor, int limit) throws IOException {
        if (descriptor == null) throw new EOFException("Provider pipe is unavailable");
        try (DataInputStream input = new DataInputStream(new ParcelFileDescriptor.AutoCloseInputStream(descriptor))) {
            int length = input.readInt();
            if (length < 0 || length > limit) throw new IOException("Provider pipe exceeded its frame limit");
            byte[] bytes = new byte[length];
            input.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }
}
