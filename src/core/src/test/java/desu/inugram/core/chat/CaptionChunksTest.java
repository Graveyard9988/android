package desu.inugram.core.chat;

import java.util.Collections;
import java.util.List;

public final class CaptionChunksTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void roundTrip(String text, int first, int next) {
        int start = 0;
        StringBuilder joined = new StringBuilder();
        for (int end : CaptionChunks.ends(text, first, next, Collections.emptyList())) {
            check(end > start && text.codePointCount(start, end) <= (start == 0 ? first : next));
            check(end == text.length() || !Character.isLowSurrogate(text.charAt(end)));
            joined.append(text, start, end);
            start = end;
        }
        check(text.contentEquals(joined));
    }

    public static void main(String[] args) {
        for (String sample : new String[]{"", "a", "سلام جهان\n", "😀", "👩‍💻", "á", "✈️", "hello https://example.org/ سلام "}) {
            for (int n : new int[]{1, 1024, 1025, 4096, 65536}) {
                String value = String.join("", Collections.nCopies(n, sample));
                roundTrip(value, 1024, 4096);
                roundTrip(value, 4096, 4096);
            }
        }
        List<int[]> link = Collections.singletonList(new int[]{7, 13});
        check(CaptionChunks.ends("123456789abcdef", 10, 12, link).get(0) == 7);
        check(CaptionChunks.ends("123456\nabc d", 10, 12, Collections.emptyList()).get(0) == 7);
        check(CaptionChunks.ends("12345👩‍💻abc", 7, 12, Collections.emptyList()).get(0) == 5);
        String max = String.join("", Collections.nCopies(65536, "a"));
        check(CaptionChunks.ends(max, 1024, 4096, Collections.emptyList()).size() == 17);
    }
}
