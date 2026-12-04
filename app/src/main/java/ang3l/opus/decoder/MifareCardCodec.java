package ang3l.opus.decoder;

import java.util.Arrays;
import java.util.Locale;

/**
 * Pure-Java encoder/decoder for the 16-page MIFARE Ultralight occasional
 * card image used by OpusDecoder.
 *
 * <p>Two bit orders are used by the existing decoders and this class keeps
 * both, deliberately:
 *
 * <ul>
 *   <li><b>FixedArea (pages 5-7)</b> — {@link AtlasFiles#readBits} MSB-first
 *       (bit 0 = MSB of byte 0).</li>
 *   <li><b>Page 3 and trip slots (pages 8-15)</b> — the legacy
 *       {@code Utils.bytesToInt} order, reproduced by {@link #readLegacy} and
 *       inverted by {@link #writeLegacy}.</li>
 * </ul>
 *
 * <p>No Android imports, so the whole codec runs in host/JVM tests.
 */
public final class MifareCardCodec {

    public static final int PAGE_COUNT = 16;
    public static final int PAGE_SIZE = 4;

    private MifareCardCodec() {
    }

    // ------------------------------------------------------------------
    // Field models
    // ------------------------------------------------------------------

    /** Spirtech FixedArea, pages 5-7 (96 bits). */
    public static final class FixedArea {
        public int mask;       // FA 0-3
        public int product14;  // FA 4-17, the real NumeroProduit
        public int operator8;  // FA 18-25
        public int network6;   // FA 26-31 (seller/network family)
        public int ddv;        // FA 32-45, 1997-based day count
        public int dlu;        // FA 46-59, 1997-based day count
        public int unused;     // FA 60-63
        public int cert;       // FA 64-95, page-7 certificate/signature

        /** Legacy 6-bit network view of FA 18-23. */
        public int legacyNetwork6() {
            return (operator8 >> 2) & 0x3F;
        }

        /** Legacy BitTest view of FA 24. */
        public int bitTest() {
            return (operator8 >> 1) & 1;
        }

        /** Legacy 7-bit seller view of FA 25-31. */
        public int seller7() {
            return ((operator8 & 0x01) << 6) | (network6 & 0x3F);
        }

        /** Collapsed 16-bit app code: (mask << 12) | (product14 >> 2). */
        public int legacyProduct16() {
            return ((mask & 0x0F) << 12) | ((product14 >> 2) & 0x0FFF);
        }
    }

    /** One 16-byte trip slot: pages 8-11 or 12-15. */
    public static final class TripSlot {
        public int prefix6;    // p0 bits 0-5
        public int date14;     // p0 bits 6-19, 1997-based day count
        public int mins0;      // p0 bits 20-30, journey/origin time
        public int mins1;      // p1 bits 0-10, displayed event time
        public int bus9;       // p1 bits 11-19
        public int code12;     // p1 bits 20-31
        public int code8;      // p2 bits 0-7
        public int reserved8;  // p2 bits 8-15 (0 on every sample)
        public int tail10;     // p2 bits 16-31 (MAC/nonce candidate)
        public int context7;   // p3 bits 0-6 (0x10/0x11/0x00)
        public int operator8;  // p3 bits 7-14
        public int reserved1;  // p3 bit 15 (0 on every sample)
        public int tail11;     // p3 bits 16-31 (MAC/nonce candidate)
        public boolean empty;
    }

    /** Page 3 state, kept as raw bytes because the OTP bitmap has several
     *  canonical states (full, subscription, exhausted, unary run). */
    public static final class Page3 {
        public byte[] raw = new byte[PAGE_SIZE];

        public boolean full() {
            return raw[0] == 0 && raw[1] == 0 && raw[2] == 0 && raw[3] == 0;
        }

        public boolean subscription() {
            return (raw[0] & 0xFF) == 0x80
                    && raw[1] == 0 && raw[2] == 0 && raw[3] == 0;
        }

        public boolean exhausted() {
            return (raw[0] & raw[1] & raw[2] & raw[3]) == 0xFF;
        }
    }

    // ------------------------------------------------------------------
    // MSB-first bits (FixedArea)
    // ------------------------------------------------------------------

    /** Read a big-endian bit field, MSB first (matches AtlasFiles.readBits). */
    public static int readMsb(byte[] data, int firstBit, int length) {
        if (data == null) return -1;
        int value = 0;
        for (int i = 0; i < length; i++) {
            int bit = firstBit + i;
            int index = bit >> 3;
            if (index >= data.length) return -1;
            value = (value << 1) | ((data[index] >> (7 - (bit & 7))) & 1);
        }
        return value;
    }

    /** Write a big-endian bit field, MSB first. */
    public static void writeMsb(byte[] data, int firstBit, int length, int value) {
        for (int i = 0; i < length; i++) {
            int bit = firstBit + i;
            int index = bit >> 3;
            int mask = 1 << (7 - (bit & 7));
            if (((value >> (length - 1 - i)) & 1) != 0) data[index] |= (byte) mask;
            else data[index] &= (byte) ~mask;
        }
    }

    // ------------------------------------------------------------------
    // Legacy bits (page 3 / trip slots), inverse of Utils.bytesToInt
    // ------------------------------------------------------------------

    /** Exact copy of {@code Utils.bytesToInt}. */
    public static int readLegacy(byte[] data, int indexFirstBit, int length) {
        int currentByte = indexFirstBit / 8;
        int firstBit = indexFirstBit % 8;
        int lastByte = (indexFirstBit + length - 1) / 8;
        int lastBit = (indexFirstBit + length - 1) % 8;
        int result = 0;
        int mask;
        int offset;
        while (currentByte < lastByte) {
            offset = 8 * (lastByte - currentByte - 1) + lastBit + 1;
            mask = 0xFF >> firstBit;
            result += (data[currentByte] & mask) << offset;
            firstBit = 0;
            currentByte += 1;
        }
        mask = 0xFF >> firstBit;
        result += (data[currentByte] & mask) >> (7 - lastBit);
        return result;
    }

    /**
     * Write a field so that {@link #readLegacy} returns {@code value}.
     *
     * <p>The legacy reader is not a simple MSB/LSB order (the first byte's
     * low bits are the high part of the field), so the inverse is built from
     * the reader itself: for every data bit in the field's byte range, set
     * that bit alone in a scratch copy and record which logical bit it feeds.
     */
    public static void writeLegacy(byte[] data, int firstBit, int length, int value) {
        int startByte = firstBit / 8;
        int endByte = (firstBit + length - 1) / 8;
        int totalBits = data.length * 8;
        boolean[] isField = new boolean[totalBits];
        int[] logical = new int[totalBits];
        byte[] scratch = new byte[data.length];
        int from = Math.max(0, startByte * 8);
        int to = Math.min(totalBits, (endByte + 1) * 8);
        for (int p = from; p < to; p++) {
            Arrays.fill(scratch, (byte) 0);
            scratch[p / 8] = (byte) (1 << (p % 8));
            int v = readLegacy(scratch, firstBit, length);
            if (v != 0) {
                isField[p] = true;
                logical[p] = Integer.numberOfTrailingZeros(v);
            }
        }
        for (int p = from; p < to; p++) {
            if (!isField[p]) continue;
            int mask = 1 << (p % 8);
            if (((value >> logical[p]) & 1) != 0) data[p / 8] |= (byte) mask;
            else data[p / 8] &= (byte) ~mask;
        }
    }

    // ------------------------------------------------------------------
    // FixedArea
    // ------------------------------------------------------------------

    public static FixedArea decodeFixedArea(byte[] pages5to7) {
        FixedArea fa = new FixedArea();
        if (pages5to7 == null || pages5to7.length < 12) return fa;
        fa.mask = readMsb(pages5to7, 0, 4);
        fa.product14 = readMsb(pages5to7, 4, 14);
        fa.operator8 = readMsb(pages5to7, 18, 8);
        fa.network6 = readMsb(pages5to7, 26, 6);
        fa.ddv = readMsb(pages5to7, 32, 14);
        fa.dlu = readMsb(pages5to7, 46, 14);
        fa.unused = readMsb(pages5to7, 60, 4);
        fa.cert = readMsb(pages5to7, 64, 32);
        return fa;
    }

    public static void encodeFixedArea(FixedArea fa, byte[] pages5to7) {
        if (pages5to7 == null || pages5to7.length < 12) {
            throw new IllegalArgumentException("FixedArea needs 12 bytes");
        }
        Arrays.fill(pages5to7, 0, 12, (byte) 0);
        writeMsb(pages5to7, 0, 4, fa.mask);
        writeMsb(pages5to7, 4, 14, fa.product14);
        writeMsb(pages5to7, 18, 8, fa.operator8);
        writeMsb(pages5to7, 26, 6, fa.network6);
        writeMsb(pages5to7, 32, 14, fa.ddv);
        writeMsb(pages5to7, 46, 14, fa.dlu);
        writeMsb(pages5to7, 60, 4, fa.unused);
        writeMsb(pages5to7, 64, 32, fa.cert);
    }

    // ------------------------------------------------------------------
    // Trip slots
    // ------------------------------------------------------------------

    public static TripSlot decodeTripSlot(byte[][] pages, int firstPage) {
        TripSlot s = new TripSlot();
        if (pages == null || firstPage < 0 || firstPage + 3 >= pages.length) return s;
        byte[] p0 = pages[firstPage];
        byte[] p1 = pages[firstPage + 1];
        byte[] p2 = pages[firstPage + 2];
        byte[] p3 = pages[firstPage + 3];
        if (p0 == null || p1 == null || p2 == null || p3 == null) return s;
        s.prefix6 = readLegacy(p0, 0, 6);
        s.date14 = readLegacy(p0, 6, 14);
        s.mins0 = readLegacy(p0, 20, 11);
        s.mins1 = readLegacy(p1, 0, 11);
        s.bus9 = readLegacy(p1, 11, 9);
        s.code12 = readLegacy(p1, 20, 12);
        s.code8 = readLegacy(p2, 0, 8);
        s.reserved8 = readLegacy(p2, 8, 8);
        s.tail10 = readLegacy(p2, 16, 16);
        s.context7 = readLegacy(p3, 0, 7);
        s.operator8 = readLegacy(p3, 7, 8);
        s.reserved1 = readLegacy(p3, 15, 1);
        s.tail11 = readLegacy(p3, 16, 16);
        s.empty = allZero(p0) && allZero(p1);
        return s;
    }

    public static void encodeTripSlot(TripSlot s, byte[][] pages, int firstPage) {
        if (pages == null || firstPage < 0 || firstPage + 3 >= pages.length) {
            throw new IllegalArgumentException("trip slot out of range");
        }
        byte[] p0 = new byte[PAGE_SIZE];
        byte[] p1 = new byte[PAGE_SIZE];
        byte[] p2 = new byte[PAGE_SIZE];
        byte[] p3 = new byte[PAGE_SIZE];
        writeLegacy(p0, 0, 6, s.prefix6);
        writeLegacy(p0, 6, 14, s.date14);
        writeLegacy(p0, 20, 11, s.mins0);
        writeLegacy(p0, 31, 1, 0);
        writeLegacy(p1, 0, 11, s.mins1);
        writeLegacy(p1, 11, 9, s.bus9);
        writeLegacy(p1, 20, 12, s.code12);
        writeLegacy(p2, 0, 8, s.code8);
        writeLegacy(p2, 8, 8, s.reserved8);
        writeLegacy(p2, 16, 16, s.tail10);
        writeLegacy(p3, 0, 7, s.context7);
        writeLegacy(p3, 7, 8, s.operator8);
        writeLegacy(p3, 15, 1, s.reserved1);
        writeLegacy(p3, 16, 16, s.tail11);
        pages[firstPage] = p0;
        pages[firstPage + 1] = p1;
        pages[firstPage + 2] = p2;
        pages[firstPage + 3] = p3;
    }

    // ------------------------------------------------------------------
    // Page 3 / page 4
    // ------------------------------------------------------------------

    /**
     * Encode page 3 from a remaining-trip count.  The decoder counts leading
     * zeros from bit 31, so remaining N maps to a single 1 at logical bit
     * {@code 31 - N}; N=0 maps to {@code 00000001}, a full card to all-zero.
     */
    public static byte[] encodePage3(int remaining, int total,
                                     boolean subscription, boolean exhausted) {
        if (subscription) return bytes("80000000");
        if (exhausted) return bytes("FFFFFFFF");
        if (remaining <= 0) return bytes("00000001");
        if (remaining >= 32) return new byte[PAGE_SIZE];
        if (total > 0 && remaining >= total) return new byte[PAGE_SIZE];
        byte[] p3 = new byte[PAGE_SIZE];
        writeLegacy(p3, 31 - remaining, 1, 1);
        return p3;
    }

    /** Mirror of Contract's ticket count: leading zeros from bit 31. */
    public static int decodeRemaining(byte[] page3, int total) {
        if (page3 == null || page3.length < PAGE_SIZE) return 0;
        if (page3[0] == 0 && page3[1] == 0 && page3[2] == 0 && page3[3] == 0) {
            return total > 0 ? total : 0;
        }
        int n = 0;
        while (n < 32 && readLegacy(page3, 31 - n, 1) == 0) n++;
        return total > 0 ? Math.min(n, total) : n;
    }

    /** Page 4 is a 16-bit value stored twice: p4[0:2] == p4[2:4]. */
    public static int decodePage4Value(byte[] page4) {
        if (page4 == null || page4.length < 2) return 0;
        return ((page4[0] & 0xFF) << 8) | (page4[1] & 0xFF);
    }

    public static byte[] encodePage4(int value16) {
        int hi = (value16 >> 8) & 0xFF;
        int lo = value16 & 0xFF;
        return new byte[]{(byte) hi, (byte) lo, (byte) hi, (byte) lo};
    }

    // ------------------------------------------------------------------
    // Small helpers
    // ------------------------------------------------------------------

    public static byte[][] blankPages() {
        byte[][] pages = new byte[PAGE_COUNT][PAGE_SIZE];
        for (int i = 0; i < PAGE_COUNT; i++) Arrays.fill(pages[i], (byte) 0);
        return pages;
    }

    public static byte[][] copyPages(byte[][] source) {
        byte[][] out = blankPages();
        if (source == null) return out;
        for (int i = 0; i < PAGE_COUNT && i < source.length; i++) {
            if (source[i] != null) {
                out[i] = Arrays.copyOf(source[i], PAGE_SIZE);
            }
        }
        return out;
    }

    public static boolean allZero(byte[] data) {
        if (data == null) return true;
        for (byte b : data) if (b != 0) return false;
        return true;
    }

    public static byte[] bytes(String hex) {
        if (hex == null) return new byte[0];
        String s = hex.replaceAll("\\s", "");
        if ((s.length() & 1) != 0) throw new IllegalArgumentException("odd hex length");
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    public static String hex(byte[] data) {
        if (data == null) return "";
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        return sb.toString();
    }

    public static String pagesHex(byte[][] pages, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i <= to && i < pages.length; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(hex(pages[i]));
        }
        return sb.toString();
    }

    /** ISO/IEC 14443-3 CRC-A, returned low byte first. */
    public static byte[] crcA(byte[] data) {
        int crc = 0x6363;
        for (byte b : data) {
            int ch = (b ^ crc) & 0xFF;
            ch = (ch ^ (ch << 4)) & 0xFF;
            crc = ((crc >> 8) ^ (ch << 8) ^ (ch << 3) ^ (ch >> 4)) & 0xFFFF;
        }
        return new byte[]{(byte) (crc & 0xFF), (byte) ((crc >> 8) & 0xFF)};
    }

    /** Append CRC-A to a raw ISO14443-A frame. */
    public static byte[] withCrc(byte[] frame) {
        byte[] crc = crcA(frame);
        byte[] out = Arrays.copyOf(frame, frame.length + 2);
        out[frame.length] = crc[0];
        out[frame.length + 1] = crc[1];
        return out;
    }
}
