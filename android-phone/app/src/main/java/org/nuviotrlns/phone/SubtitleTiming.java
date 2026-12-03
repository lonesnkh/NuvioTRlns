package org.nuviotrlns.phone;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.util.Consumer;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.text.CuesWithTiming;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleParser;
import java.util.function.LongSupplier;

@UnstableApi
final class SubtitleTiming implements SubtitleParser.Factory {
    private final DefaultSubtitleParserFactory delegate = new DefaultSubtitleParserFactory();
    private final LongSupplier offset;

    SubtitleTiming(LongSupplier offset) { this.offset = offset; }
    @Override public boolean supportsFormat(Format format) { return delegate.supportsFormat(format); }
    @Override public int getCueReplacementBehavior(Format format) { return delegate.getCueReplacementBehavior(format); }

    @Override public SubtitleParser create(Format format) {
        SubtitleParser parser = delegate.create(format);
        long delay = offset.getAsLong() * 1000;
        if (delay == 0 || !"text/vtt".equals(format.sampleMimeType)) return parser;
        return new SubtitleParser() {
            @Override public int getCueReplacementBehavior() { return parser.getCueReplacementBehavior(); }
            @Override public void reset() { parser.reset(); }

            @Override public void parse(byte[] data, int start, int length, OutputOptions options, Consumer<CuesWithTiming> output) {
                OutputOptions translated = options.startTimeUs == C.TIME_UNSET ? options :
                        options.outputAllCues ? OutputOptions.cuesAfterThenRemainingCuesBefore(Math.max(0, options.startTimeUs - delay)) :
                                OutputOptions.onlyCuesAfter(Math.max(0, options.startTimeUs - delay));
                parser.parse(data, start, length, translated, cues -> {
                    CuesWithTiming shifted = shift(cues, delay);
                    if (shifted != null) output.accept(shifted);
                });
            }
        };
    }

    static CuesWithTiming shift(CuesWithTiming original, long delay) {
        if (original.startTimeUs == C.TIME_UNSET || delay == 0) return original;
        long start = original.startTimeUs + delay;
        if (original.durationUs == C.TIME_UNSET) return new CuesWithTiming(original.cues, Math.max(0, start), C.TIME_UNSET);
        long end = start + original.durationUs;
        return end <= 0 ? null : new CuesWithTiming(original.cues, Math.max(0, start), end - Math.max(0, start));
    }
}
