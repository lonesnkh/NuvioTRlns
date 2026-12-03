package org.nuviotrlns.phone;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import okhttp3.Call;

final class ProviderSearchControl {
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final Set<Call> calls = ConcurrentHashMap.newKeySet();
    private final BiConsumer<Integer, Integer> progress;
    final boolean auto;
    final long deadlineNanos = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
    private volatile boolean familyReady;

    ProviderSearchControl(boolean auto, BiConsumer<Integer, Integer> progress) {
        this.auto = auto;
        this.progress = progress;
    }

    boolean cancelled() { return cancelled.get(); }
    boolean familyReady() { return familyReady; }
    void familyReady(boolean available) { familyReady = available; }
    void update(int complete, int total) { if (!cancelled()) progress.accept(complete, total); }
    void track(Call call) {
        calls.add(call);
        if (cancelled()) call.cancel();
    }
    void untrack(Call call) { calls.remove(call); }
    void cancel() {
        cancelled.set(true);
        calls.forEach(Call::cancel);
    }
}
