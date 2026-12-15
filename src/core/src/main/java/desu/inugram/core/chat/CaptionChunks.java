package desu.inugram.core.chat;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CaptionChunks {
    private CaptionChunks() {}

    // Telegram limits count code points, while entity offsets and the returned boundaries use UTF-16.
    public static List<Integer> ends(String text, int captionLimit, int messageLimit, List<int[]> atomic) {
        if (captionLimit < 1 || messageLimit < 1) throw new IllegalArgumentException();
        List<Integer> result = new ArrayList<>();
        BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(text);
        int remaining = text.codePointCount(0, text.length());
        int start = 0;
        while (remaining > 0) {
            int limit = start == 0 ? captionLimit : messageLimit;
            if (remaining <= limit) {
                result.add(text.length());
                break;
            }
            int hard = text.offsetByCodePoints(start, limit);
            int end = hard;
            while (end > start && !safe(text, characters, end)) end = text.offsetByCodePoints(end, -1);
            if (end == start) end = hard;
            for (int[] range : atomic) {
                if (start < range[0] && range[0] < end && end < range[1] && safe(text, characters, range[0])) {
                    end = range[0];
                }
            }
            int word = -1;
            for (int i = end; i > start + (end - start) / 2; i = text.offsetByCodePoints(i, -1)) {
                int cp = text.codePointBefore(i);
                if (!Character.isWhitespace(cp) || !safe(text, characters, i)) continue;
                boolean inside = false;
                for (int[] range : atomic) {
                    if (range[0] < i && i < range[1]) { inside = true; break; }
                }
                if (inside) continue;
                if (cp == '\n') { word = i; break; }
                if (word < 0) word = i;
            }
            if (word > start) end = word;
            result.add(end);
            remaining -= text.codePointCount(start, end);
            start = end;
        }
        return result;
    }

    private static boolean safe(String text, BreakIterator iterator, int at) {
        if (at <= 0 || at >= text.length()) return true;
        int next = text.codePointAt(at);
        int previous = text.codePointBefore(at);
        if (next == 0x200D || previous == 0x200D || next == 0xFE0F ||
                (next >= 0x1F3FB && next <= 0x1F3FF)) return false;
        return iterator.isBoundary(at);
    }
}
