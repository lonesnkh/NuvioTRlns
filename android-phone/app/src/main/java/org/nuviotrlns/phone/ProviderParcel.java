package org.nuviotrlns.phone;

import android.os.ParcelFileDescriptor;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/** Binder sends the read end only. Payload bytes stay out of its shared transaction buffer. */
final class ProviderParcel {
    static final int SCRIPT = 384 * 1024;
    static final int HTTP = 1024 * 1024;
    static final int WIRE = (HTTP * 4 / 3) + 32 * 1024;
    static final int RESULT = 256 * 1024;
    private static final java.util.concurrent.ExecutorService WRITERS = Executors.newFixedThreadPool(12);
    private ProviderParcel() {}
    static final class Transfer extends IOException { Transfer(IOException cause) { super(cause); } }

    static ParcelFileDescriptor write(String data) {
        try {
            byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > WIRE) return null;
            var descriptors = ParcelFileDescriptor.createReliablePipe();
            WRITERS.execute(() -> {
                try (var output = new ParcelFileDescriptor.AutoCloseOutputStream(descriptors[1])) {
                    output.write(bytes);
                } catch (IOException disconnected) { }
            });
            return descriptors[0];
        } catch (IOException unavailable) { return null; }
    }

    static String read(ParcelFileDescriptor descriptor, int limit) throws IOException {
        if (descriptor == null) throw new Transfer(new IOException());
        try (var input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
             var output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1; ) {
                if (output.size() + count > limit) throw new ProviderHttp.ResponseLimit(output.size() + count, limit);
                output.write(buffer, 0, count);
            }
            descriptor.checkError();
            return output.toString(StandardCharsets.UTF_8.name());
        } catch (ProviderHttp.ResponseLimit large) { throw large; }
        catch (IOException broken) { throw new Transfer(broken); }
    }
}
