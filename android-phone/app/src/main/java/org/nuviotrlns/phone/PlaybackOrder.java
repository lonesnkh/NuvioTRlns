package org.nuviotrlns.phone;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

final class PlaybackOrder {
    record Evidence(int failures, long startupMs, int height, boolean turkish, boolean audioKnown) {
        static final Evidence UNKNOWN = new Evidence(0, 0, 0, false, false);
    }
    private final int size;
    private final Set<Integer> attempted = new HashSet<>();
    private int current = -1;
    private long position;

    PlaybackOrder(int size, long position) { this.size = size; this.position = Math.max(0, position); }

    static List<FamilyApi.Stream> rank(List<FamilyApi.Stream> family, List<FamilyApi.Stream> user, boolean original,
                                       Function<URI, Evidence> evidence) {
        var sources = new LinkedHashMap<String, FamilyApi.Stream>();
        for (var group : java.util.Arrays.asList(family, user)) for (var stream : group) {
            URI uri = stream.uri().normalize();
            String key = uri.getHost().toLowerCase(java.util.Locale.ROOT) + uri.getRawPath() + "?" + uri.getRawQuery();
            sources.putIfAbsent(key, stream);
        }
        var rows = new ArrayList<>(sources.values());
        var scores = new java.util.HashMap<URI, Integer>();
        for (var row : rows) scores.put(row.uri(), score(evidence.apply(row.uri()), original));
        rows.sort((a, b) -> Integer.compare(scores.get(b.uri()), scores.get(a.uri())));
        return rows;
    }

    private static int score(Evidence evidence, boolean original) {
        int audio = !original && evidence.turkish() ? 90 : !original && evidence.audioKnown() ? -25 : 0;
        return audio - Math.min(5, evidence.failures()) * 120 +
                Math.min(22, evidence.height() / 100) - (int)Math.min(18, evidence.startupMs() / 500);
    }

    int current() { return current; }
    long position() { return position; }
    void observe(long positionMs) { if (positionMs >= 0) position = positionMs; }
    int select(int index) {
        if (index < 0 || index >= size) return -1;
        current = index;
        attempted.add(index);
        return index;
    }
    int next() {
        for (int i = 0; i < size; i++) if (!attempted.contains(i)) return select(i);
        return -1;
    }
}
