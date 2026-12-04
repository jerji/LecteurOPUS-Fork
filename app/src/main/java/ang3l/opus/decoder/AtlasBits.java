package ang3l.opus.decoder;

/**
 * Small MSB-first bit reader shared by the pure-Java ATLAS decoders.
 *
 * <p>The card layouts in {@code docs/atlas} are all written as
 * "offset/length" bit fields where the first bit of a byte is the most
 * significant one.  This is the same convention as
 * {@code ang3l.opus.decoder.Utils.bytesToInt()}, but it does not pull in Android
 * classes, so it can be exercised from the plain-JVM tests.
 */
final class AtlasBits {

    private final byte[] data;
    private final int bitLength;
    private int position;

    AtlasBits(byte[] data) {
        this.data = data == null ? new byte[0] : data;
        this.bitLength = this.data.length * 8;
    }

    int position() {
        return position;
    }

    int remaining() {
        return Math.max(0, bitLength - position);
    }

    boolean has(int bits) {
        return bits >= 0 && position + bits <= bitLength;
    }

    /**
     * Read {@code bits} bits, MSB first.  Returns -1 when the requested
     * range is past the end of the record; callers keep the raw bytes and
     * mark the record truncated.
     */
    int read(int bits) {
        if (!has(bits)) return -1;
        int value = 0;
        for (int i = 0; i < bits; i++) {
            int bitIndex = position + i;
            int b = data[bitIndex >> 3] & 0xFF;
            int bit = (b >> (7 - (bitIndex & 7))) & 1;
            value = (value << 1) | bit;
        }
        position += bits;
        return value;
    }

    /** Read {@code bits} bits as an unsigned long (for 32-bit fields). */
    long readLong(int bits) {
        if (!has(bits)) return -1L;
        long value = 0;
        for (int i = 0; i < bits; i++) {
            int bitIndex = position + i;
            int b = data[bitIndex >> 3] & 0xFF;
            value = (value << 1) | ((b >> (7 - (bitIndex & 7))) & 1);
        }
        position += bits;
        return value;
    }

    /** Skip {@code bits}; returns false when the record is too short. */
    boolean skip(int bits) {
        if (!has(bits)) return false;
        position += bits;
        return true;
    }
}
