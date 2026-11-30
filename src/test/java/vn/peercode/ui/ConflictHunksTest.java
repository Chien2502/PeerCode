package vn.peercode.ui;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ConflictHunksTest {
    @Test void findsAndResolvesOneOfSeveralBlocksWithoutChangingNeighbors() {
        String source = "before\n<<<<<<< HEAD\nleft one\n=======\nright one\n>>>>>>> feature\nmiddle\n<<<<<<< HEAD\nleft two\n=======\nright two\n>>>>>>> feature\nafter\n";
        assertEquals(2, ConflictHunks.find(source).size());
        assertEquals("before\nleft one\nmiddle\n<<<<<<< HEAD\nleft two\n=======\nright two\n>>>>>>> feature\nafter\n", ConflictHunks.choose(source, 0, false));
        assertEquals("before\n<<<<<<< HEAD\nleft one\n=======\nright one\n>>>>>>> feature\nmiddle\nright two\nafter\n", ConflictHunks.choose(source, 1, true));
    }

    @Test void supportsCrLfAndLeavesUnclosedMarkersForManualRepair() {
        String source = "<<<<<<< local\r\nours\r\n=======\r\ntheirs\r\n>>>>>>> remote\r\n";
        assertEquals(1, ConflictHunks.find(source).size());
        assertEquals("theirs\r\n", ConflictHunks.choose(source, 0, true));
        assertEquals(0, ConflictHunks.find("<<<<<<< unclosed\ncontent\n").size());
        assertThrows(IndexOutOfBoundsException.class, () -> ConflictHunks.choose(source, 1, false));
    }

    @Test void supportsDiff3MarkersAndUnclosedMarkerBeforeValidBlock() {
        String diff3 = "top\n<<<<<<< HEAD\nours line\n||||||| base\nbase line\n=======\ntheirs line\n>>>>>>> feature\nbottom\n";
        assertEquals(1, ConflictHunks.find(diff3).size());
        assertEquals("top\nours line\nbottom\n", ConflictHunks.choose(diff3, 0, false));
        assertEquals("top\ntheirs line\nbottom\n", ConflictHunks.choose(diff3, 0, true));

        String withStrayStart = "<<<<<<< stray marker\nsome text\n<<<<<<< HEAD\nours\n=======   \ntheirs\n>>>>>>> feature\n";
        assertEquals(1, ConflictHunks.find(withStrayStart).size());
        assertEquals("<<<<<<< stray marker\nsome text\nours\n", ConflictHunks.choose(withStrayStart, 0, false));
        assertEquals(0, ConflictHunks.find("<<<<<<<<<< not a git marker\nx\n=======\ny\n>>>>>>> end\n").size());
    }
}
