package vn.peercode.ui;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Lossless editing is offered only for complete, valid UTF-8 previews. */
public final class PreviewText {
    public static final int EDIT_LIMIT = 256 * 1024;
    private static final Pattern MARKERS = Pattern.compile("(?m)^(<<<<<<<(?: |$)|=======[ \\t]*$|>>>>>>>(?: |$)|\\|\\|\\|\\|\\|\\|\\|(?: |$))");
    private PreviewText() {}

    public static boolean editable(byte[] bytes) {
        if (bytes == null || bytes.length > EDIT_LIMIT) return false;
        for (byte value : bytes) if (value == 0) return false;
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException error) { return false; }
    }

    public static boolean unresolved(String text) { return MARKERS.matcher(text).find(); }

    public static byte[] encodeEdited(String text, byte[] original) {
        if (original != null) {
            String source = new String(original, StandardCharsets.UTF_8);
            if (source.contains("\r\n") && !source.replace("\r\n", "").contains("\n"))
                text = text.replace("\r\n", "\n").replace("\n", "\r\n");
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
