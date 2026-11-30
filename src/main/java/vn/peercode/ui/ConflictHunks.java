package vn.peercode.ui;

import java.util.ArrayList;
import java.util.List;

/** Finds standard Git conflict blocks while preserving every byte outside a chosen block. */
public final class ConflictHunks {
    public record Hunk(int start, int end, String mergedSide, String incomingSide) {}
    private ConflictHunks() {}

    public static List<Hunk> find(String text) {
        if (text == null || text.isEmpty()) return List.of();
        List<Hunk> found = new ArrayList<>();
        int start = -1, payloadStart = -1, baseStart = -1, divider = -1, incomingStart = -1;
        for (int lineStart = 0; lineStart < text.length();) {
            int lineEnd = lineStart;
            while (lineEnd < text.length() && text.charAt(lineEnd) != '\n' && text.charAt(lineEnd) != '\r') lineEnd++;
            String line = text.substring(lineStart, lineEnd);
            int next = lineEnd;
            if (next < text.length() && text.charAt(next) == '\r') next++;
            if (next < text.length() && text.charAt(next) == '\n') next++;
            if (line.matches("<<<<<<<(?: .*)?") && divider < 0) {
                start = lineStart; payloadStart = next; baseStart = -1; divider = -1; incomingStart = -1;
            } else if (start >= 0 && divider < 0 && baseStart < 0 && line.matches("\\|\\|\\|\\|\\|\\|\\|(?: .*)?")) {
                baseStart = lineStart;
            } else if (start >= 0 && divider < 0 && line.matches("=======[ \\t]*")) {
                divider = lineStart; incomingStart = next;
            } else if (start >= 0 && divider >= 0 && line.matches(">>>>>>>(?: .*)?")) {
                int mergedEnd = baseStart >= 0 ? baseStart : divider;
                found.add(new Hunk(start, next, text.substring(payloadStart, mergedEnd), text.substring(incomingStart, lineStart)));
                start = payloadStart = baseStart = divider = incomingStart = -1;
            }
            lineStart = next;
        }
        return List.copyOf(found);
    }

    public static String choose(String text, int index, boolean incoming) {
        List<Hunk> hunks = find(text);
        if (index < 0 || index >= hunks.size()) throw new IndexOutOfBoundsException("Conflict hunk index");
        Hunk hunk = hunks.get(index);
        String replacement = incoming ? hunk.incomingSide() : hunk.mergedSide();
        return text.substring(0, hunk.start()) + replacement + text.substring(hunk.end());
    }
}
