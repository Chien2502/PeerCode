package vn.peercode.ui;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class PreviewTextTest {
    @Test void neverOffersLossyEditingForBinaryMalformedOrClippedPreviews() {
        assertFalse(PreviewText.editable(new byte[] {(byte) 0xff}));
        assertFalse(PreviewText.editable(new byte[] {0}));
        assertFalse(PreviewText.editable(new byte[PreviewText.EDIT_LIMIT + 1]));
        assertFalse(PreviewText.editable(null));
        assertTrue(PreviewText.editable(new byte[0]));
        assertTrue(PreviewText.editable("Tiếng Việt\n".getBytes(StandardCharsets.UTF_8)));
    }
    @Test void preservesUniformCrLfAndRecognizesAllDiff3Markers() {
        assertArrayEquals("a\r\nb\r\n".getBytes(StandardCharsets.UTF_8), PreviewText.encodeEdited("a\nb\n", "old\r\n".getBytes(StandardCharsets.UTF_8)));
        assertTrue(PreviewText.unresolved("||||||| BASE\nold\n"));
        assertTrue(PreviewText.unresolved("<<<<<<< ours\n"));
        assertTrue(PreviewText.unresolved("=======\n"));
        assertTrue(PreviewText.unresolved("=======   \t\n"));
        assertTrue(PreviewText.unresolved(">>>>>>> theirs\n"));
        assertFalse(PreviewText.unresolved("value = 5; // ======= example\n"));
    }
}
