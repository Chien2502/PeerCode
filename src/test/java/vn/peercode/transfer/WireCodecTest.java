package vn.peercode.transfer;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import org.junit.jupiter.api.Test;

class WireCodecTest {
    @Test
    void rejectsAnOversizedControlFrameBeforeAllocation() {
        byte[] header = java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(ProtocolLimits.MAX_CONTROL_FRAME_BYTES + 1).array();
        assertThrows(java.io.IOException.class, () -> WireCodec.readRequest(new DataInputStream(new ByteArrayInputStream(header))));
    }

    @Test
    void rejectsNegativeControlFrameLength() {
        byte[] header = java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(-1).array();
        assertThrows(java.io.IOException.class, () -> WireCodec.readRequest(new DataInputStream(new ByteArrayInputStream(header))));
    }
}
