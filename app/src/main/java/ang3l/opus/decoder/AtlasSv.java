package ang3l.opus.decoder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Decoders for the Calypso / OPUS stored-value frames.
 *
 * <p>Response layout and request encodings come from
 * {@code docs/atlas/04-stored-value.md}.  The class has no Android
 * dependencies so the same decoders are used by the activity and by the
 * plain-JVM tests.
 */
public final class AtlasSv {

    private AtlasSv() {
    }

    /** Decoded SVGet response (INS 0x7C). */
    public static final class SvGet {
        public boolean v2;
        /** P2 requested by the probe (0x07 reload, 0x09 debit), or -1. */
        public int p2 = -1;
        public int kvc = -1;
        public int svtNum = -1;
        public byte[] lastSv;
        public byte[] challenge;
        public byte[] balance;
        public int balanceValue;
        public byte[] logs;
        public final List<SvLog> svLogs = new ArrayList<>();
        public final List<String> notes = new ArrayList<>();
    }

    /**
     * A reload/debit log record or an SVGet response fragment of one.  Field
     * offsets come from docs/atlas/04-stored-value.md §6/§7.
     *
     * <p>{@link #complete} means the expected bytes for this fragment/profile
     * are present, not necessarily that a full 29-byte EF record was read.
     * The C card deliberately copies only 22 bytes of the reload log and
     * 19 bytes of the debit log into an SVGet response; those fragments are
     * complete for their profile.  {@link #expectedLength} records the length
     * that was expected and {@link #truncated} is the inverse of
     * {@link #complete}.  Fields past the copied fragment (for example
     * {@code oldLastSv}/{@code check} on a 22-byte reload fragment) stay empty
     * rather than being invented.
     */
    public static final class SvLog {
        public String kind = "unknown"; // reload / debit / unknown
        public byte[] raw;
        public boolean complete;
        public boolean truncated;
        /** Expected bytes for the profile: 29 full record, 22 reload copy, 19 debit copy. */
        public int expectedLength;
        public byte[] transactionRef;
        public byte[] transactionData;
        public byte[] newBalance;
        public int newBalanceValue;
        public int amountValue;
        public int newSvtNum = -1;
        public byte[] oldLastSv;
        public byte[] check;
        public final List<String> notes = new ArrayList<>();

        public String transactionRefHex() { return AtlasCatalog.hex(transactionRef); }
        public String transactionDataHex() { return AtlasCatalog.hex(transactionData); }
        public String oldLastSvHex() { return AtlasCatalog.hex(oldLastSv); }
        public String checkHex() { return AtlasCatalog.hex(check); }
        public String newBalanceHex() { return AtlasCatalog.hex(newBalance); }
    }

    /**
     * Parse the data part of an SVGet response (status word removed).
     *
     * @param data response data bytes
     * @param v2   true when P1 == 1 (v2 frame, 6-byte last-SV)
     */
    public static SvGet decodeGet(byte[] data, boolean v2) {
        return decodeGet(data, v2, -1);
    }

    /**
     * Parse the data part of an SVGet response and decode the trailing log
     * records using the P2 profile.
     *
     * @param data response data bytes
     * @param v2   true when P1 == 1 (v2 frame, 6-byte last-SV)
     * @param p2   SVGet P2 (0x07 reload, 0x09 debit) or -1 when unknown
     */
    public static SvGet decodeGet(byte[] data, boolean v2, int p2) {
        SvGet out = new SvGet();
        out.v2 = v2;
        out.p2 = p2;
        if (data == null || data.length == 0) {
            out.notes.add("SVGet returned no data");
            return out;
        }
        int header = v2 ? 20 : 11;
        if (data.length < header) {
            out.notes.add("SVGet response is " + data.length + " bytes; "
                    + (v2 ? "v2" : "v1") + " header needs " + header);
            return out;
        }
        if (v2) {
            out.challenge = slice(data, 0, 8);
            out.kvc = data[8] & 0xFF;
            out.svtNum = u16(data, 9);
            out.lastSv = slice(data, 11, 17);
            out.balance = slice(data, 17, 20);
        } else {
            out.kvc = data[0] & 0xFF;
            out.svtNum = u16(data, 1);
            out.lastSv = slice(data, 3, 6);
            out.challenge = slice(data, 6, 8);
            out.balance = slice(data, 8, 11);
        }
        out.balanceValue = amountValue(out.balance);
        if (data.length > header) {
            out.logs = slice(data, header, data.length);
            out.notes.add("trailing log data: " + out.logs.length + " bytes");
            out.svLogs.addAll(decodeLogs(out.logs, p2, v2));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // SV log records (reload / debit)
    // ------------------------------------------------------------------

    /** Full 29-byte reload EF record. */
    public static SvLog decodeReloadLog(byte[] data) {
        return decodeReloadLog(data, RELOAD_LOG_FULL);
    }

    /**
     * Decode a reload log record or the shorter SVGet reload fragment.
     *
     * @param expectedLength 29 for a full EF record, 22 for the C SVGet
     *                       reload copy; pass the profile length so
     *                       {@code complete} is not misread as truncation.
     */
    public static SvLog decodeReloadLog(byte[] data, int expectedLength) {
        SvLog log = new SvLog();
        log.kind = "reload";
        log.raw = data == null ? new byte[0] : data;
        log.transactionRef = slice(log.raw, 0, 5);
        log.newBalance = slice(log.raw, 5, 8);
        log.newBalanceValue = amountValue(log.newBalance);
        log.transactionData = concat(slice(log.raw, 8, 16), slice(log.raw, 16, 20));
        if (log.transactionData.length >= 3) {
            log.amountValue = amountValue(slice(log.transactionData, 0, 3));
        }
        if (log.raw.length >= 22) {
            log.newSvtNum = u16(log.raw, 20);
        }
        log.oldLastSv = slice(log.raw, 22, 28);
        log.check = slice(log.raw, 28, 29);
        setCompleteness(log, expectedLength);
        return log;
    }

    /** Full 29-byte debit EF record. */
    public static SvLog decodeDebitLog(byte[] data) {
        return decodeDebitLog(data, DEBIT_LOG_FULL);
    }

    /**
     * Decode a debit log record or the shorter SVGet debit fragment.
     *
     * @param expectedLength 29 for a full EF record, 19 for the C SVGet debit
     *                       copy; pass the profile length so {@code complete}
     *                       is not misread as truncation.
     */
    public static SvLog decodeDebitLog(byte[] data, int expectedLength) {
        SvLog log = new SvLog();
        log.kind = "debit";
        log.raw = data == null ? new byte[0] : data;
        log.transactionRef = slice(log.raw, 0, 8);
        log.transactionData = slice(log.raw, 8, 14);
        log.amountValue = amountValue16(slice(log.raw, 0, 2));
        log.newBalance = slice(log.raw, 14, 17);
        log.newBalanceValue = amountValue(log.newBalance);
        if (log.raw.length >= 19) {
            log.newSvtNum = u16(log.raw, 17);
        }
        log.oldLastSv = slice(log.raw, 19, 25);
        log.check = slice(log.raw, 25, 29);
        setCompleteness(log, expectedLength);
        return log;
    }

    private static final int RELOAD_LOG_FULL = 29;
    private static final int DEBIT_LOG_FULL = 29;
    /** C SVGet copies only these many bytes of each log into the response. */
    private static final int RELOAD_LOG_COPY = 22;
    private static final int DEBIT_LOG_COPY = 19;

    /**
     * Decode the trailing SVGet bytes according to the P2 profile.
     *
     * <p>From docs/atlas/04-stored-value.md §5.2 and
     * {@code include/atlas_sv_constants.h}: the reload log is read from the EF
     * but only 22 bytes are copied into the response
     * ({@code SV_GET_RELOAD_LOG_COPY}), and the debit copy is 19 bytes
     * ({@code SV_GET_DEBIT_LOG_LEN}).  A following debit fragment therefore
     * starts at offset 22, not 29, in both P2=7 and P2=9 v2 responses.  v1
     * P2=9 starts after a 3-byte gap.  When P2 is unknown, the parser tries
     * the v2 reload+debit shape.
     */
    public static List<SvLog> decodeLogs(byte[] trailing, int p2, boolean v2) {
        List<SvLog> out = new ArrayList<>();
        byte[] data = trailing == null ? new byte[0] : trailing;
        if (data.length == 0) return out;

        if (p2 == 0x07) {
            // C always copies 22 reload bytes, even for the v2 profile where
            // a 19-byte debit fragment follows at offset 22.
            int reloadLen = Math.min(RELOAD_LOG_COPY, data.length);
            out.add(decodeReloadLog(slice(data, 0, reloadLen), RELOAD_LOG_COPY));
            if (v2 && data.length > RELOAD_LOG_COPY) {
                out.add(decodeDebitLog(
                        slice(data, RELOAD_LOG_COPY, data.length), DEBIT_LOG_COPY));
            }
        } else if (p2 == 0x09) {
            if (v2) {
                if (data.length >= RELOAD_LOG_COPY) {
                    out.add(decodeReloadLog(
                            slice(data, 0, RELOAD_LOG_COPY), RELOAD_LOG_COPY));
                    if (data.length > RELOAD_LOG_COPY) {
                        out.add(decodeDebitLog(
                                slice(data, RELOAD_LOG_COPY, data.length),
                                DEBIT_LOG_COPY));
                    }
                } else {
                    // A debit-only v2 response (no reload fragment).
                    out.add(decodeDebitLog(data, DEBIT_LOG_COPY));
                }
            } else {
                int off = data.length >= RELOAD_LOG_COPY ? 3 : 0;
                out.add(decodeDebitLog(slice(data, off, data.length),
                        DEBIT_LOG_COPY));
            }
        } else {
            // Unknown P2: the SVGet probe used by the app is v2 debit
            // (P2=9), so try the reload fragment first, then a debit
            // fragment.  A 29-byte EF record is decoded as a debit log
            // because that is the probe used by CardReader.
            if (data.length >= RELOAD_LOG_COPY) {
                out.add(decodeReloadLog(
                        slice(data, 0, RELOAD_LOG_COPY), RELOAD_LOG_COPY));
                if (data.length > RELOAD_LOG_COPY) {
                    out.add(decodeDebitLog(
                            slice(data, RELOAD_LOG_COPY, data.length),
                            DEBIT_LOG_COPY));
                }
            } else {
                out.add(decodeDebitLog(data, DEBIT_LOG_COPY));
            }
        }
        return out;
    }

    private static void setCompleteness(SvLog log, int expected) {
        log.expectedLength = expected;
        log.truncated = log.raw.length < expected;
        log.complete = !log.truncated;
        if (log.truncated) {
            log.notes.add("truncated: " + log.raw.length + " of "
                    + expected + " bytes for this " + log.kind + " fragment");
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        if (a == null || a.length == 0) return b == null ? new byte[0] : b;
        if (b == null || b.length == 0) return a;
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /**
     * Decode the Calypso 3-byte signed amount (SV balance / reload amount).
     * Mirrors {@code sv_amount_value()} in AML_Calypso.c.
     */
    public static int amountValue(byte[] amount) {
        if (amount == null || amount.length < 3) return 0;
        int b0 = amount[0] & 0xFF;
        int b1 = amount[1] & 0xFF;
        int b2 = amount[2] & 0xFF;
        long v;
        if ((b0 & 0x80) != 0) {
            v = ((b2 ^ 0xFF) | ((b1 ^ 0xFF) << 8) | ((long) b0 << 16)) ^ 0xFF00FFFFL;
        } else {
            v = ((long) b0 << 16) | ((long) b1 << 8) | b2;
        }
        return (int) v;
    }

    public static String amountToString(byte[] amount) {
        if (amount == null || amount.length < 3) return "n/a";
        int v = amountValue(amount);
        return String.format(Locale.US, "%d (raw %s)", v, AtlasCatalog.hex(amount));
    }

    /**
     * SVDebit uses a 2-byte signed amount (bit 15 is the sign), unlike the
     * 3-byte SV balance/reload amount.
     */
    public static int amountValue16(byte[] amount) {
        if (amount == null || amount.length < 2) return 0;
        return (short) (((amount[0] & 0xFF) << 8) | (amount[1] & 0xFF));
    }

    public static String amountToString16(byte[] amount) {
        if (amount == null || amount.length < 2) return "n/a";
        return String.format(Locale.US, "%d (raw %s)",
                amountValue16(amount), AtlasCatalog.hex(amount));
    }

    /**
     * Decode an SVReload (0xB8) or SVDebit (0xBA/0xBC) command, including the
     * MAC input that the terminal must sign.  Returns printable lines.
     */
    public static List<String> decodeCommand(byte[] apdu) {
        List<String> out = new ArrayList<>();
        if (apdu == null || apdu.length < 5) {
            out.add("short SV command");
            return out;
        }
        int ins = apdu[1] & 0xFF;
        int p1 = apdu[2] & 0xFF;
        int p2 = apdu[3] & 0xFF;
        int lc = apdu[4] & 0xFF;
        boolean v2 = p1 == 1;
        out.add(AtlasCatalog.describeApdu(apdu));
        if (apdu.length < 5 + lc) {
            out.add("truncated: Lc=" + lc + " but only " + (apdu.length - 5) + " data bytes");
            return out;
        }
        byte[] payload = new byte[lc];
        System.arraycopy(apdu, 5, payload, 0, lc);

        if (ins == 0xB8) {
            int expected = v2 ? 28 : 23;
            if (lc != expected) {
                out.add("warning: SVReload Lc=" + lc + " (expected " + expected + ")");
            }
            if (lc >= 9) {
                out.add("amount to add: " + amountToString(slice(payload, 6, 9)));
                out.add("transaction ref: " + AtlasCatalog.hex(slice(payload, 1, 6)));
            }
            int macLen = v2 ? 10 : 5;
            if (lc >= 18 + macLen) {
                out.add("MAC: " + AtlasCatalog.hex(slice(payload, 18, 18 + macLen)));
            }
            out.add("MAC input: " + AtlasCatalog.hex(macInput(apdu, payload, 0xB8, v2)));
        } else if (ins == 0xBA || ins == 0xBC) {
            int expected = v2 ? 25 : 20;
            if (lc != expected) {
                out.add("warning: SVDebit Lc=" + lc + " (expected " + expected + ")");
            }
            if (lc >= 3) {
                out.add("amount: " + amountToString16(slice(payload, 1, 3)));
                out.add("transaction ref: " + AtlasCatalog.hex(slice(payload, 3, 9)));
            }
            int macLen = v2 ? 10 : 5;
            if (lc >= 15 + macLen) {
                out.add("MAC: " + AtlasCatalog.hex(slice(payload, 15, 15 + macLen)));
            }
            out.add("MAC input: " + AtlasCatalog.hex(macInput(apdu, payload, ins, v2)));
        } else {
            out.add("not an SV reload/debit command");
        }
        return out;
    }

    private static byte[] macInput(byte[] apdu, byte[] payload, int ins, boolean v2) {
        int len = (ins == 0xB8) ? 18 : 15;
        int extra = v2 ? 1 : 0;
        byte[] input = new byte[4 + extra + len];
        int p = 0;
        if (v2) input[p++] = 0x03;
        input[p++] = apdu[1]; // INS
        input[p++] = apdu[2]; // P1
        input[p++] = apdu[3]; // P2
        input[p++] = apdu[4]; // Lc
        System.arraycopy(payload, 0, input, p, Math.min(len, payload.length));
        return input;
    }

    private static int u16(byte[] d, int off) {
        return ((d[off] & 0xFF) << 8) | (d[off + 1] & 0xFF);
    }

    private static byte[] slice(byte[] d, int from, int to) {
        int end = Math.min(to, d.length);
        if (from >= end) return new byte[0];
        byte[] r = new byte[end - from];
        System.arraycopy(d, from, r, 0, r.length);
        return r;
    }
}
