package ang3l.opus.decoder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Recovered ATLAS / OPUS constants used by the decoder UI.
 *
 * <p>Everything in this class comes from {@code projects/atlas/docs/atlas/*} and
 * {@code private/card-image/profile.json}.  It is deliberately free of
 * Android imports so it can be exercised by a plain JVM test:
 *
 * <pre>
 *   app/src/test/java/ang3l/opus/decoder/AtlasCatalogTest.java
 * </pre>
 *
 * <p>Sources:
 * <ul>
 *   <li>APDU/CLA/INS/SW: docs/atlas/02-apdu.md</li>
 *   <li>FID/SFI/OID/object ids: docs/atlas/03-filesystem.md + card-image/profile.json</li>
 *   <li>SV frame layout: docs/atlas/04-stored-value.md</li>
 *   <li>ATR/FCI tags: docs/atlas/06-atr-fci.md</li>
 *   <li>perso profile table: Firebase remote config {@code hce_card_type_mapping}
 *       recovered in device/app-data/.../frc_1:*_firebase_activate.json</li>
 * </ul>
 */
public final class AtlasCatalog {

    private AtlasCatalog() {
    }

    // ------------------------------------------------------------------
    // Files: FID / SFI / OID
    // ------------------------------------------------------------------

    /** A file or key object recovered from the ATLAS image or the app read rule. */
    public static final class FileInfo {
        public final int fid;
        public final int sfi;      // -1 when the object has no SFI
        public final String name;
        public final String note;
        /** True when the OpusDecoder app actually reads/selects this object. */
        public final boolean appReads;

        FileInfo(int fid, int sfi, String name, String note, boolean appReads) {
            this.fid = fid;
            this.sfi = sfi;
            this.name = name;
            this.note = note;
            this.appReads = appReads;
        }
    }

    private static final FileInfo[] FILES = new FileInfo[]{
            // Master file / DFs
            new FileInfo(0x3F00, 0x05, "MF", "master file (dwStartFSAddr)", false),
            new FileInfo(0x3F02, -1, "Calypso application DF", "SVGet target (MK_API_Find_Calypso)", false),
            new FileInfo(0x2000, 0x05, "OPUS application DF", "virtual-card image DF", false),

            // Files recovered from the Chrono virtual card image.
            new FileInfo(0x0002, 0x15, "debit log EF", "29-byte records, MF level", false),
            new FileInfo(0x0003, 0x1D, "log EF", "29-byte records, MF level", false),
            new FileInfo(0x3F04, 0x25, "key/security EF", "MF-level key object; carries MF AID", false),
            new FileInfo(0x2004, 0x25, "key/security EF", "OPUS-level key object; carries Transit AID", false),
            new FileInfo(0x2002, 0x15, "debit log EF", "29-byte records", false),
            new FileInfo(0x2003, 0x1D, "log EF", "29-byte records", false),
            new FileInfo(0x2001, 0x3D, "contract / environment EF", "58 bytes; app reads it as Expiration", true),
            new FileInfo(0x2010, 0x45, "transit / trip EF", "87 bytes; app reads 3 records", true),
            new FileInfo(0x2020, 0x4D, "contract / subscription EF", "232 bytes; app reads 4 records", true),
            new FileInfo(0x202A, -1, "ticket EF 1", "app reads record 1", true),
            new FileInfo(0x202B, -1, "ticket EF 2", "app reads record 1", true),
            new FileInfo(0x202C, -1, "ticket EF 3", "app reads record 1", true),
            new FileInfo(0x202D, -1, "ticket EF 4", "app reads record 1", true),
            new FileInfo(0x202E, -1, "ticket EF 5", "extra slot probe (G10)", true),
            new FileInfo(0x202F, -1, "ticket EF 6", "extra slot probe (G10)", true),
            new FileInfo(0x2030, 0x8D, "application data EF", "116 bytes", false),
            new FileInfo(0x2040, 0xED, "application data EF", "116 bytes", false),
            new FileInfo(0x2050, 0xF5, "application data EF", "29 bytes", false),
            new FileInfo(0x2069, 0xCD, "application data EF", "29 bytes; CAL descriptor 0x02", false),

            // Montreal contract probe files read by CardReader (MTL_CONTRACT_FILES).
            // The file ids come from the STM log flow; their semantics are not
            // confirmed, so they are labelled as probes rather than invented.
            new FileInfo(0x3C1D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x441D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x4C1D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x541D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x5C1D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x641D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x6C1D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x741D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x7C1D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x841D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),
            new FileInfo(0x8C1D, -1, "Montreal contract probe", "CardReader MTL_CONTRACT_FILES", true),

            // Key objects (short object IDs, not FIDs).
            new FileInfo(0x0502, 0x05, "key object", "8-byte key/security object", false),
            new FileInfo(0x8630, 0x05, "SV debit key object", "OID 0x86, object ID 0x30, 35-byte record", false),
    };

    /**
     * Record files from the physical-card read rule ({@code cdm.readrule}):
     * SELECT Transit AID A000000291D12404009101, SELECT MF, then 29-byte
     * records.  The semantics of these SFIs are not published by the app, so
     * they are labelled by their read-rule position rather than invented.
     */
    private static final int[] READ_RULE_SFIS = {0x07, 0x08, 0x1E, 0x09, 0x19, 0x1D, 0x11};
    private static final int[] READ_RULE_RECORDS = {1, 3, 1, 4, 1, 3, 4};

    /** Short object IDs used by SV/secure-session lookups. */
    private static final int[] KEY_IDS = {0x21, 0x27, 0x30, 0x14, 0x15};

    public static FileInfo findFid(int fid) {
        for (FileInfo f : FILES) {
            if (f.fid == fid) return f;
        }
        return null;
    }

    /** All FIDs in the recovered map, in declaration order (G20). */
    public static int[] knownFids() {
        int[] out = new int[FILES.length];
        for (int i = 0; i < FILES.length; i++) out[i] = FILES[i].fid;
        return out;
    }

    /** Human-readable mapping for an SFI; SFIs are not globally unique. */
    public static String describeSfi(int sfi) {
        StringBuilder sb = new StringBuilder();
        for (FileInfo f : FILES) {
            if (f.sfi == sfi) {
                if (sb.length() > 0) sb.append(" / ");
                sb.append(f.name).append(" 0x").append(String.format(Locale.US, "%04X", f.fid));
            }
        }
        int idx = readRuleIndex(sfi);
        if (idx >= 0) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append("read-rule SFI 0x").append(String.format(Locale.US, "%02X", sfi))
                    .append(" (").append(READ_RULE_RECORDS[idx]).append(" x 29-byte records)");
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    public static int readRuleIndex(int sfi) {
        for (int i = 0; i < READ_RULE_SFIS.length; i++) {
            if (READ_RULE_SFIS[i] == sfi) return i;
        }
        return -1;
    }

    public static String readRuleSummary() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < READ_RULE_SFIS.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(String.format(Locale.US, "SFI %02X x%d", READ_RULE_SFIS[i],
                    READ_RULE_RECORDS[i]));
        }
        return sb.toString();
    }

    /** One line per read-rule SFI with the recovered role (or UNKNOWN). */
    public static String readRuleDetail() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < READ_RULE_SFIS.length; i++) {
            if (i > 0) sb.append("; ");
            String role = readRuleRole(READ_RULE_SFIS[i]);
            sb.append(String.format(Locale.US, "SFI %02X x%d %s",
                    READ_RULE_SFIS[i], READ_RULE_RECORDS[i],
                    role == null ? "UNKNOWN role" : role));
        }
        return sb.toString();
    }

    public static String describeOid(int oid) {
        switch (oid) {
            case 0x79: return "SV reload key (OID 0x79, object ID 0x27)";
            case 0x86: return "SV debit key (OID 0x86, object ID 0x30)";
            case 0x3F00: return "MF";
            case 0x0502: return "key object 0x0502";
            case 0x8630: return "SV debit key object 0x8630";
            default: return null;
        }
    }

    public static String describeKeyId(int id) {
        switch (id) {
            case 0x21: return "key object 1 / session key";
            case 0x27: return "key object 2 / SV reload key (OID 0x79)";
            case 0x30: return "key object 3 / SV debit key (OID 0x86)";
            case 0x14: return "reload log EF ({1, 0x14})";
            case 0x15: return "debit log EF ({1, 0x15})";
            default: return null;
        }
    }

    /**
     * Role of the physical-card read-rule SFIs.  SFI 07/08/09/19/1E are
     * confirmed by the recovered HID decoder ({@code xp.e}); SFI 1D/11 are
     * read by the same rule but their role is not published, so they are
     * labelled as unknown read-rule files instead of being guessed.
     */
    public static String readRuleRole(int sfi) {
        switch (sfi) {
            case 0x07: return "Environment / Holder";
            case 0x08: return "Contracts";
            case 0x09: return "Events";
            case 0x19: return "Counters (four 3-byte fields)";
            case 0x1E: return "BestContractList";
            case 0x1D: return "read-rule log file (role not published)";
            case 0x11: return "read-rule file 7 (role not published)";
            default: return null;
        }
    }

    public static int[] keyIds() {
        return KEY_IDS.clone();
    }

    // ------------------------------------------------------------------
    // APDU names / status words
    // ------------------------------------------------------------------

    public static String claName(int cla) {
        switch (cla) {
            case 0x00: return "ISO / Calypso";
            case 0x80: return "ISO proprietary";
            case 0x94: return "Calypso proprietary";
            case 0xFA: return "Calypso SV";
            case 0xC0: return "Supervisor";
            case 0xE0: return "Personalization";
            case 0xF0: return "Supervisor / test";
            default: return null;
        }
    }

    public static String insName(int cla, int ins) {
        switch (ins) {
            case 0xA4: return "SELECT";
            case 0xB0: return "READ BINARY";
            case 0xD0:
            case 0xD6: return "UPDATE BINARY";
            case 0xB2: return "READ RECORD";
            case 0xB3: return "READ RECORDS (Calypso)";
            case 0xDC:
            case 0xD2: return "UPDATE RECORD";
            case 0xE2: return "APPEND RECORD";
            case 0xE0: return "CREATE FILE";
            case 0xD8: return "PUT KEY / CHANGE KEY";
            case 0x20:
                return (cla == 0xC0 || cla == 0xF0) ? "VERIFY TSC" : "VERIFY";
            case 0x24: return "CHANGE TSC";
            case 0x82:
                return (cla == 0xC0 || cla == 0xF0)
                        ? "AUTHENTICATE MASTER KEY" : "MUTUAL AUTHENTICATE";
            case 0x84: return "GET CHALLENGE";
            case 0x8A: return "OPEN SECURE SESSION";
            case 0x8E: return "CLOSE SECURE SESSION";
            case 0x7C: return "SV GET";
            case 0xB8: return (cla == 0xF0) ? "HCE SV RELOAD" : "SV RELOAD";
            case 0xBA:
            case 0xBC: return "SV DEBIT";
            case 0xCA: return "GET DATA";
            case 0xDA: return "PUT DATA";
            case 0xBE: return "GET ATR";
            case 0xC0: return "GET RESPONSE";
            case 0x04:
            case 0x44: return "INVALIDATE / REHABILITATE";
            case 0x30: return "DECREASE";
            case 0x32: return "INCREASE";
            case 0xB5: return "READ MEMORY";
            case 0xD5: return "UPDATE MEMORY";
            case 0x02: return "CLEAR MEMORY";
            case 0xDE: return "PUT NATIVE OBJECT DATA";
            case 0xEA: return "CREATE NATIVE OBJECT";
            case 0xFE: return "TERMINATE CHIP";
            default: return null;
        }
    }

    public static String swName(int sw) {
        switch (sw) {
            case 0x9000: return "success";
            case 0x6200: return "warning, state unchanged";
            case 0x6283: return "warning, invalidated / end of file";
            case 0x6400: return "execution error, no precise diagnosis";
            case 0x6700: return "wrong length";
            case 0x6881: return "command not allowed (logical channel)";
            case 0x6882: return "command not allowed (secure messaging)";
            case 0x6883: return "command not allowed (authentication)";
            case 0x6884: return "command not allowed (reference data)";
            case 0x6885: return "command not allowed (conditions)";
            case 0x6886: return "command not allowed (no precise)";
            case 0x6983: return "authentication method blocked";
            case 0x6985: return "conditions of use not satisfied";
            case 0x6988: return "security data incorrect (MAC/counter)";
            case 0x6A80: return "incorrect data in command";
            case 0x6A81: return "function not supported";
            case 0x6A82: return "file/application not found";
            case 0x6A83: return "record not found";
            case 0x6A86: return "incorrect P1/P2";
            case 0x6A88: return "referenced data not found";
            case 0x6B00: return "wrong parameters P1/P2";
            case 0x6D00: return "INS not supported";
            case 0x6E00: return "CLA not supported";
            case 0x6F00: return "technical error";
            default: return null;
        }
    }

    public static String describeSw(byte[] response) {
        if (response == null || response.length < 2) return "no status word";
        int sw = ((response[response.length - 2] & 0xFF) << 8)
                | (response[response.length - 1] & 0xFF);
        String name = swName(sw);
        return String.format(Locale.US, "%04X%s", sw,
                name == null ? "" : " (" + name + ")");
    }

    /** Short one-line decode of an APDU command header. */
    public static String describeApdu(byte[] apdu) {
        if (apdu == null || apdu.length < 4) return "short APDU";
        int cla = apdu[0] & 0xFF;
        int ins = apdu[1] & 0xFF;
        int p1 = apdu[2] & 0xFF;
        int p2 = apdu[3] & 0xFF;
        int p3 = apdu.length > 4 ? apdu[4] & 0xFF : -1;
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "CLA %02X", cla));
        String cn = claName(cla);
        if (cn != null) sb.append(" ").append(cn);
        sb.append(String.format(Locale.US, " / INS %02X", ins));
        String in = insName(cla, ins);
        if (in != null) sb.append(" ").append(in);
        sb.append(String.format(Locale.US, " P1=%02X P2=%02X", p1, p2));
        if (p3 >= 0) sb.append(" P3=").append(p3);
        if (ins == 0x7C) {
            sb.append(" | SVGet mode=").append(p1 == 1 ? "v2" : "v1")
                    .append(" key=").append(p2 == 0x07 ? "reload(0x27/0x79)"
                            : p2 == 0x09 ? "debit(0x30/0x86)" : String.format("0x%02X", p2));
        } else if (ins == 0xB8) {
            sb.append(" | SVReload mode=").append(p1 == 1 ? "v2 Lc28" : "v1 Lc23");
        } else if (ins == 0xBA || ins == 0xBC) {
            sb.append(" | SVDebit ").append(ins == 0xBC ? "undo" : "normal")
                    .append(" mode=").append(p1 == 1 ? "v2 Lc25" : "v1 Lc20");
        } else if (ins == 0xA4) {
            sb.append(" | SELECT ");
            switch (p1) {
                case 0x00: sb.append("MF"); break;
                case 0x04: sb.append("by FID"); break;
                case 0x08:
                case 0x09: sb.append("by AID"); break;
                default: sb.append(String.format("P1=%02X", p1)); break;
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // ATR / ATS
    // ------------------------------------------------------------------

    /**
     * Decode an ATR (or just its historical bytes).  Returns printable lines.
     * This is intentionally a lightweight ISO 7816-3 walk, not a full parser.
     */
    public static List<String> decodeAtr(byte[] atr) {
        List<String> out = new ArrayList<>();
        if (atr == null || atr.length == 0) return out;
        int ts = atr[0] & 0xFF;
        if (ts == 0x3B) out.add("TS=3B (direct convention)");
        else if (ts == 0x3F) out.add("TS=3F (inverse convention)");
        else {
            // Not a full ATR: treat the whole buffer as historical bytes.
            String text = ascii(atr);
            out.add("historical bytes (no ATR header): "
                    + hex(atr) + " | " + text);
            if (text.contains("SOMATLAS")) {
                out.add("fingerprint: HID SOMA Atlas 200 (OPUS/Calypso card OS)");
            }
            return out;
        }
        if (atr.length < 2) {
            out.add("T0: missing/truncated");
            return out;
        }
        int t0 = atr[1] & 0xFF;
        int y1 = (t0 >> 4) & 0x0F;
        int k = t0 & 0x0F;
        out.add(String.format(Locale.US,
                "T0=%02X (Y1=0x%X: TA1=%s TB1=%s TC1=%s TD1=%s; K=%d historical bytes)",
                t0, y1, (y1 & 1) != 0, (y1 & 2) != 0, (y1 & 4) != 0,
                (y1 & 8) != 0, k));

        int idx = 2;
        int y = y1;
        int level = 1;
        int lastProtocol = 0;
        while (y != 0) {
            if ((y & 0x01) != 0) {
                if (idx >= atr.length) { out.add("TA" + level + ": truncated"); return out; }
                int v = atr[idx++] & 0xFF;
                if (level == 1) {
                    int fi = (v >> 4) & 0x0F;
                    int di = v & 0x0F;
                    out.add(String.format(Locale.US,
                            "TA1=%02X (Fi=%d, Di=%d; bit-rate/clock parameters)",
                            v, fi, di));
                } else {
                    out.add(String.format(Locale.US,
                            "TA%d=%02X (%s)", level, v,
                            level == 2 ? "specific mode / clock stop"
                                    : "interface byte, kept raw"));
                }
            }
            if ((y & 0x02) != 0) {
                if (idx >= atr.length) { out.add("TB" + level + ": truncated"); return out; }
                int v = atr[idx++] & 0xFF;
                if (level == 1) {
                    out.add(String.format(Locale.US,
                            "TB1=%02X (PI1=0x%X, II=0x%X, programming parameters)",
                            v, (v >> 4) & 0x0F, v & 0x0F));
                } else {
                    out.add(String.format(Locale.US,
                            "TB%d=%02X (%s)", level, v,
                            level == 2 ? "block waiting time / guard time"
                                    : "interface byte, kept raw"));
                }
            }
            if ((y & 0x04) != 0) {
                if (idx >= atr.length) { out.add("TC" + level + ": truncated"); return out; }
                int v = atr[idx++] & 0xFF;
                out.add(String.format(Locale.US,
                        "TC%d=%02X (%s)", level, v,
                        level == 1 ? "N: extra guard time" : "interface byte, kept raw"));
            }
            if ((y & 0x08) != 0) {
                if (idx >= atr.length) { out.add("TD" + level + ": truncated"); return out; }
                int v = atr[idx++] & 0xFF;
                y = (v >> 4) & 0x0F;
                lastProtocol = v & 0x0F;
                out.add(String.format(Locale.US,
                        "TD%d=%02X (Y%d=0x%X: TA=%s TB=%s TC=%s TD=%s; T=%d)",
                        level, v, level + 1, y,
                        (y & 1) != 0, (y & 2) != 0, (y & 4) != 0, (y & 8) != 0,
                        lastProtocol));
            } else {
                y = 0;
            }
            level++;
        }

        int histLen = Math.min(k, atr.length - idx);
        if (histLen > 0) {
            byte[] hist = new byte[histLen];
            System.arraycopy(atr, idx, hist, 0, histLen);
            out.add("historical (" + histLen + "): " + hex(hist) + " | " + ascii(hist));
            String text = ascii(hist);
            if (text.contains("SOMATLAS")) {
                out.add("fingerprint: HID SOMA Atlas 200 (OPUS/Calypso card OS)");
            } else {
                out.add("historical category: not SOMATLAS200 (bytes kept raw)");
            }
        } else {
            out.add("historical: none");
        }
        int after = idx + histLen;
        if (after < atr.length) {
            byte[] tc = new byte[atr.length - after];
            System.arraycopy(atr, after, tc, 0, tc.length);
            if (lastProtocol == 1) {
                int calc = 0;
                for (int i = 1; i < atr.length - 1; i++) calc ^= atr[i] & 0xFF;
                out.add(String.format(Locale.US,
                        "TCK/check (%d byte%s): %s (T=1 XOR check %s: 0x%02X)",
                        tc.length, tc.length == 1 ? "" : "s", hex(tc),
                        tc.length == 1
                                ? ((tc[0] & 0xFF) == calc ? "OK" : "MISMATCH")
                                : "unknown", calc));
            } else {
                out.add("trailing bytes after historical (not a T=1 TCK): " + hex(tc));
            }
        }
        if (idx > atr.length) {
            out.add("ATR TRUNCATED: interface/historical bytes extend past the buffer");
        }
        return out;
    }

    /** Decode a 7-byte NXP UID from Mifare pages 0-2 (BCC check included). */
    public static List<String> decodeMifareUid(byte[][] pages) {
        List<String> out = new ArrayList<>();
        if (pages == null || pages.length < 3
                || pages[0] == null || pages[0].length < 4
                || pages[1] == null || pages[1].length < 4
                || pages[2] == null || pages[2].length < 1) {
            return out;
        }
        int u0 = pages[0][0] & 0xFF;
        int u1 = pages[0][1] & 0xFF;
        int u2 = pages[0][2] & 0xFF;
        int bcc0 = pages[0][3] & 0xFF;
        int u3 = pages[1][0] & 0xFF;
        int u4 = pages[1][1] & 0xFF;
        int u5 = pages[1][2] & 0xFF;
        int u6 = pages[1][3] & 0xFF;
        int bcc1 = pages[2][0] & 0xFF;
        int calc0 = 0x88 ^ u0 ^ u1 ^ u2;
        int calc1 = u3 ^ u4 ^ u5 ^ u6;
        String uid = String.format(Locale.US, "%02X:%02X:%02X:%02X:%02X:%02X:%02X",
                u0, u1, u2, u3, u4, u5, u6);
        out.add("UID (NXP 7-byte): " + uid);
        out.add(String.format(Locale.US,
                "BCC0=%02X %s (0x88^UID0..2 = %02X)", bcc0,
                bcc0 == calc0 ? "OK" : "MISMATCH", calc0));
        out.add(String.format(Locale.US,
                "BCC1=%02X %s (UID3..6 = %02X)", bcc1,
                bcc1 == calc1 ? "OK" : "MISMATCH", calc1));
        return out;
    }

    // ------------------------------------------------------------------
    // FCI / FCP TLV
    // ------------------------------------------------------------------

    public static String tlvTagName(int tag) {
        switch (tag) {
            case 0x61: return "application template";
            case 0x6F: return "FCI template";
            case 0x62: return "FCP template";
            case 0x70: return "Calypso GET DATA FCI (tag 70)";
            case 0x84: return "DF name / AID";
            case 0x4F: return "DF name / AID (GET DATA)";
            case 0x52: return "historical bytes / ATR (GET DATA)";
            case 0x5F: return "historical bytes / ATR (GET DATA)";
            case 0xA5: return "FCI proprietary";
            case 0xBF0C: return "FCI issuer discretionary";
            case 0x53: return "discretionary data";
            case 0x80: return "file size";
            case 0x81: return "file size / OID (Calypso)";
            case 0x82: return "file descriptor";
            case 0x83: return "file identifier";
            case 0x85: return "Calypso proprietary FCI";
            case 0x86: return "access conditions";
            case 0x88: return "life-cycle status";
            case 0x8A: return "SFI";
            case 0x8C: return "security attributes";
            case 0x9F0C: return "maximum command data length";
            case 0xC0: return "EF list (GET DATA)";
            case 0xC1: return "EF list entry (GET DATA)";
            case 0x29: return "proprietary data (GET DATA)";
            default: return null;
        }
    }

    /**
     * Human-readable AID / DF name.  Only the identifiers recovered from the
     * app and the card image are named; anything else keeps its hex/ASCII.
     */
    public static String aidName(byte[] aid) {
        if (aid == null || aid.length == 0) return null;
        String hex = hex(aid);
        if (hex.equals("A000000291D12404009101")) {
            return "OPUS Transit AID (cdm.readrule)";
        }
        if (hex.equals("A000000291D12404009001")) {
            return "OPUS MF / legacy AID (card-image 0x3F04)";
        }
        if (hex.equals("315449432E494341")) {
            return "1TIC.ICA (Montreal OPUS applet)";
        }
        if (hex.startsWith("A000000291D124")) {
            return "ARTM / OPUS AID prefix (A000000291D124)";
        }
        return null;
    }

    /** Describe the length/format of a tag UID. */
    public static List<String> describeUid(byte[] uid) {
        List<String> out = new ArrayList<>();
        if (uid == null || uid.length == 0) {
            out.add("UID: not captured");
            return out;
        }
        out.add(String.format(Locale.US, "UID (%d bytes / %d bits): %s",
                uid.length, uid.length * 8, colonHex(uid)));
        if (uid.length == 4) out.add("UID format: 4-byte single-size UID (NFC-A)");
        else if (uid.length == 7) out.add("UID format: 7-byte double-size UID (NFC-A)");
        else if (uid.length == 10) out.add("UID format: 10-byte triple-size UID (NFC-A)");
        else if (uid.length == 8) out.add("UID format: 8-byte serial/UID (NFC-B or card serial)");
        else out.add("UID format: " + uid.length + "-byte identifier (not a standard NFC UID size)");
        return out;
    }

    /**
     * One-line card/application technology summary.  {@code techList} is the
     * Android {@code Tag.getTechList()} string, {@code historical} the
     * ISO-DEP historical bytes, and {@code tagDescription} the MIFARE
     * GET_VERSION description when available.
     */
    public static String describeTechnology(String techList, byte[] historical,
                                            String tagDescription) {
        StringBuilder sb = new StringBuilder();
        String techs = techList == null ? "" : techList;
        if (techs.contains("IsoDep")) {
            sb.append("ISO-DEP / ISO 14443-4");
        } else if (techs.contains("MifareUltralight")) {
            sb.append("MIFARE Ultralight (NFC-A)");
        } else if (techs.contains("NfcB")) {
            sb.append("NFC-B");
        } else if (techs.contains("NfcA")) {
            sb.append("NFC-A");
        } else {
            sb.append("unknown NFC technology");
        }
        if (tagDescription != null && !tagDescription.isEmpty()) {
            sb.append(" | ").append(tagDescription);
        }
        if (historical != null && historical.length > 0) {
            String text = ascii(historical);
            if (text.contains("SOMATLAS")) {
                sb.append(" | HID SOMA Atlas 200 (OPUS/Calypso card OS)");
            }
        }
        if (techs.contains("IsoDep") && historical != null
                && historical.length > 0 && !ascii(historical).contains("SOMATLAS")) {
            sb.append(" | Calypso application (historical bytes do not carry the "
                    + "SOMATLAS200 fingerprint)");
        }
        return sb.toString();
    }

    private static boolean isConstructedTag(int tag) {
        return tag == 0x61 || tag == 0x6F || tag == 0x62 || tag == 0xA5
                || tag == 0xBF0C || tag == 0x53 || tag == 0x70;
    }

    /** Parse a BER-TLV FCI/FCP buffer into printable lines. */
    public static List<String> parseTlv(byte[] data) {
        List<String> out = new ArrayList<>();
        if (data == null || data.length == 0) return out;
        try {
            parseTlv(data, 0, data.length, 0, out);
        } catch (RuntimeException e) {
            out.add("TLV parse stopped: " + e.getMessage() + " (raw " + hex(data) + ")");
        }
        return out;
    }

    private static int parseTlv(byte[] d, int pos, int end, int depth, List<String> out) {
        while (pos < end) {
            int tagStart = pos;
            int tag = d[pos++] & 0xFF;
            if ((tag & 0x1F) == 0x1F) {
                if (pos >= end) break;
                tag = (tag << 8) | (d[pos++] & 0xFF);
            }
            if (pos >= end) break;
            int lenByte = d[pos++] & 0xFF;
            int len;
            if (lenByte <= 0x7F) {
                len = lenByte;
            } else {
                int n = lenByte & 0x7F;
                if (n == 0 || n > 3 || pos + n > end) break;
                len = 0;
                for (int i = 0; i < n; i++) len = (len << 8) | (d[pos++] & 0xFF);
            }
            if (len < 0 || pos + len > end) {
                out.add(indent(depth) + String.format(Locale.US,
                        "tag %04X len %d TRUNCATED (have %d)", tag, len, end - pos));
                break;
            }
            String name = tlvTagName(tag);
            String tagHex = tag <= 0xFF
                    ? String.format(Locale.US, "%02X", tag)
                    : String.format(Locale.US, "%04X", tag);
            String label = tagHex + (name == null
                    ? " UNKNOWN TAG" : " " + name);
            byte[] value = new byte[len];
            System.arraycopy(d, pos, value, 0, len);
            String extra = "";
            if (tag == 0x80 && len <= 2) {
                extra = " = " + unsigned(value);
            } else if (tag == 0x81 && len <= 2) {
                extra = " = " + unsigned(value);
            } else if (tag == 0x83 && len == 2) {
                extra = " = FID " + hex(value);
            } else if (tag == 0x8A && len == 1) {
                extra = " = " + String.format(Locale.US, "0x%02X", value[0] & 0xFF);
            } else if ((tag == 0x84 || tag == 0x4F || tag == 0x53) && len > 0) {
                String aid = aidName(value);
                extra = " | " + ascii(value) + (aid == null ? "" : " (" + aid + ")");
            } else if (tag == 0x82 && len >= 1) {
                extra = " = " + hex(value) + " (" + describeFileDescriptor(value[0]) + ")";
            } else if (tag == 0x88 && len >= 1) {
                extra = " = " + hex(value) + " (" + describeLifeCycle(value[0]) + ")";
            } else if (tag == 0x86 && len > 0) {
                extra = " = " + hex(value) + " (AC bytes: " + describeAcBytes(value) + ")";
            } else if (tag == 0x9F0C && len > 0) {
                extra = " = " + unsigned(value);
            } else if (tag == 0x8C || tag == 0x29 || tag == 0x52 || tag == 0x5F) {
                extra = " = " + hex(value);
            }
            out.add(indent(depth) + label + " len=" + len
                    + (isConstructedTag(tag) ? "" : " : " + hex(value) + extra));
            if (tag == 0x85 && len > 0) {
                appendCalypsoFci(out, depth + 1, value);
            }
            pos += len;
            if (isConstructedTag(tag)) {
                parseTlv(d, pos - len, pos, depth + 1, out);
            }
            if (pos <= tagStart) break; // safety
        }
        return pos;
    }

    /** ISO 7816-4 file descriptor byte (also used by the ATLAS object header). */
    public static String describeFileDescriptor(int descr) {
        StringBuilder sb = new StringBuilder();
        int type = descr & 0x0F;
        switch (type) {
            case 0x01: sb.append("transparent EF"); break;
            case 0x02: sb.append("fixed-record EF"); break;
            case 0x04: sb.append("variable-record EF"); break;
            case 0x06: sb.append("cyclic-record EF"); break;
            case 0x08: sb.append("DF (EF-DF)"); break;
            case 0x09: sb.append("DF (DF-DF)"); break;
            default: sb.append("type 0x").append(String.format(Locale.US, "%X", type)); break;
        }
        if ((descr & 0x38) == 0x38) sb.append(", DF descriptor 0x38");
        if ((descr & 0x40) != 0) sb.append(", linked-next bit");
        if ((descr & 0x80) != 0) sb.append(", extended bit");
        return sb.toString();
    }

    /** Calypso/ISO life-cycle status byte.  Unknown values stay raw. */
    public static String describeLifeCycle(int life) {
        switch (life & 0xFF) {
            case 0x00: return "no information / not initialised";
            case 0x01: return "created";
            case 0x02: return "initialised";
            case 0x04: return "activated";
            case 0x05: return "deactivated";
            case 0x0C: return "invalidated (CAL 0x0C)";
            case 0x0D: return "invalidated (CAL 0x0D)";
            case 0x0E: return "invalidated (CAL 0x0E)";
            case 0x0F: return "invalidated (CAL 0x0F)";
            default: return "unknown life-cycle 0x" + String.format(Locale.US, "%02X", life & 0xFF);
        }
    }

    /** Decode the ISO access-condition bytes for display. */
    public static String describeAcBytes(byte[] ac) {
        if (ac == null || ac.length == 0) return "none";
        int always = 0x1F;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ac.length; i++) {
            if (i > 0) sb.append('/');
            int v = ac[i] & 0xFF;
            if (v == always) sb.append("ALWAYS");
            else if (v == 0x00) sb.append("00");
            else sb.append(String.format(Locale.US, "%02X", v));
        }
        return sb.toString();
    }

    /** Decode the fixed 23-byte Calypso proprietary FCI payload (tag 0x85). */
    private static void appendCalypsoFci(List<String> out, int depth, byte[] v) {
        if (v.length < 23) {
            out.add(indent(depth) + "Calypso FCI payload TRUNCATED: " + v.length
                    + " of 23 bytes; raw " + hex(v));
        }
        String[] names = {
                "SFI", "AC length", "file descriptor",
                "AC0 / size-hi / record length", "AC1 / record count",
                "AC record-number", "AC record-length", "AC life-cycle",
                "AC2", "AC3", "AC4", "AC5", "AC6", "LCSI flags",
                "file size / key SFI", "FID2 / key KIF", "FID3 / key KIF",
                "FID1 / key KVC", "SFI-hi / KIF", "SFI-lo / KIF",
                "FID length", "OID high", "OID low"
        };
        for (int i = 0; i < names.length && i < v.length; i++) {
            out.add(indent(depth) + String.format(Locale.US, "%02d %-30s = %02X",
                    i, names[i], v[i] & 0xFF));
        }
    }

    /**
     * Extract the first value of {@code tag} from a BER-TLV buffer.  Handles
     * one- and two-byte tags and short/long lengths; returns null if absent.
     */
    public static byte[] extractTag(byte[] data, int wantedTag) {
        if (data == null || data.length == 0) return null;
        int pos = 0;
        while (pos < data.length) {
            int tag = data[pos++] & 0xFF;
            if ((tag & 0x1F) == 0x1F) {
                if (pos >= data.length) return null;
                tag = (tag << 8) | (data[pos++] & 0xFF);
            }
            if (pos >= data.length) return null;
            int lenByte = data[pos++] & 0xFF;
            int len;
            if (lenByte <= 0x7F) {
                len = lenByte;
            } else {
                int n = lenByte & 0x7F;
                if (n == 0 || n > 3 || pos + n > data.length) return null;
                len = 0;
                for (int i = 0; i < n; i++) len = (len << 8) | (data[pos++] & 0xFF);
            }
            if (len < 0 || pos + len > data.length) return null;
            if (tag == wantedTag) {
                byte[] value = new byte[len];
                System.arraycopy(data, pos, value, 0, len);
                return value;
            }
            if (isConstructedTag(tag)) {
                byte[] inner = new byte[len];
                System.arraycopy(data, pos, inner, 0, len);
                byte[] found = extractTag(inner, wantedTag);
                if (found != null) return found;
            }
            pos += len;
        }
        return null;
    }

    /** DF name / AID from an FCI response, if present. */
    public static byte[] extractAid(byte[] fci) {
        byte[] aid = extractTag(fci, 0x84);
        if (aid == null) aid = extractTag(fci, 0x4F);
        return aid;
    }

    /**
     * Decode an ISO 14443-4 ATS (Answer To Select / HiLayerResponse).
     *
     * <p>Android returns the ATS for NFC-A ISO-DEP tags.  The first byte is
     * TL, the second T0 (FSCI + CID/NAD + TA/TB/TC presence); optional
     * interface bytes and historical bytes follow.  Truncation is labelled
     * explicitly instead of throwing.
     */
    public static List<String> decodeAts(byte[] ats) {
        List<String> out = new ArrayList<>();
        if (ats == null || ats.length == 0) {
            out.add("ATS: not available");
            return out;
        }
        if ((ats[0] & 0xFF) == 0x3B || (ats[0] & 0xFF) == 0x3F) {
            // Some stacks return the full ATR as the HiLayerResponse.
            out.add("HiLayerResponse looks like an ATR, not an ATS");
            out.addAll(decodeAtr(ats));
            return out;
        }
        String earlyText = ascii(ats);
        if (earlyText.contains("SOMATLAS")) {
            out.add("HiLayerResponse is the SOMATLAS200 historical block, not an ATS");
            out.addAll(decodeAtr(ats));
            return out;
        }
        int tl = ats[0] & 0xFF;
        out.add(String.format(Locale.US, "ATS TL=%d (length byte; buffer %d bytes)",
                tl, ats.length));
        if (tl != ats.length) {
            out.add("ATS length mismatch: TL=" + tl + " but " + ats.length
                    + " bytes captured (truncated/extra bytes kept raw)");
        }
        if (ats.length < 2) {
            out.add("ATS T0: missing");
            return out;
        }
        int t0 = ats[1] & 0xFF;
        int fsci = t0 & 0x0F;
        boolean ta = (t0 & 0x80) != 0;
        boolean tb = (t0 & 0x40) != 0;
        boolean tc = (t0 & 0x20) != 0;
        boolean cid = (t0 & 0x10) != 0;
        boolean nad = (t0 & 0x08) != 0;
        // ISO 14443-4 T0 bit assignment.
        out.add(String.format(Locale.US,
                "ATS T0=%02X (FSCI=%d, TA=%s, TB=%s, TC=%s, CID=%s, NAD=%s)",
                t0, fsci, ta, tb, tc, cid, nad));
        int idx = 2;
        if (ta && idx < ats.length) {
            int v = ats[idx++] & 0xFF;
            out.add(String.format(Locale.US,
                    "ATS TA=%02X (DS=%d, DR=%d, RFU=0x%02X)",
                    v, (v >> 7) & 1, (v >> 6) & 1, v & 0x3F));
        } else if (ta) {
            out.add("ATS TA: declared but truncated");
        }
        if (tb && idx < ats.length) {
            int v = ats[idx++] & 0xFF;
            out.add(String.format(Locale.US,
                    "ATS TB=%02X (SFGI=%d, FWI=%d)",
                    v, (v >> 4) & 0x0F, v & 0x0F));
        } else if (tb) {
            out.add("ATS TB: declared but truncated");
        }
        if (tc && idx < ats.length) {
            int v = ats[idx++] & 0xFF;
            out.add(String.format(Locale.US,
                    "ATS TC=%02X (protocol/RFU byte, kept raw)", v));
        } else if (tc) {
            out.add("ATS TC: declared but truncated");
        }
        if (idx < ats.length) {
            byte[] hist = new byte[ats.length - idx];
            System.arraycopy(ats, idx, hist, 0, hist.length);
            out.add("ATS historical (" + hist.length + "): " + hex(hist)
                    + " | " + ascii(hist));
            String text = ascii(hist);
            if (text.contains("SOMATLAS")) {
                out.add("ATS fingerprint: HID SOMA Atlas 200 (OPUS/Calypso card OS)");
            }
        } else {
            out.add("ATS historical: none");
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Operator / product helpers
    // ------------------------------------------------------------------

    /** Operator names from res/xml/operators.xml, available without a Context. */
    public static String operatorName(int id) {
        switch (id) {
            case 20: return "RTC";
            case 8: return "STM";
            case 24: return "STL";
            case 12: return "RTL";
            case 16: return "RTM";
            case 64: return "STLévis";
            case 88: return "REM";
            default: return null;
        }
    }

    // ------------------------------------------------------------------
    // hce_card_type_mapping (zones + transport_category -> perso)
    // ------------------------------------------------------------------

    public static final class PersoProfile {
        public final String zones;
        public final String category;
        public final String perso;

        PersoProfile(String zones, String category, String perso) {
            this.zones = zones;
            this.category = category;
            this.perso = perso;
        }
    }

    /**
     * Recovered verbatim from Firebase remote config
     * {@code hce_card_type_mapping} (20 rows).  "perso" is the Spirtech/HID
     * personalization profile number.
     */
    private static final PersoProfile[] PERSO = new PersoProfile[]{
            new PersoProfile("zone_a", "all_modes", "1"),
            new PersoProfile("zone_a_b", "all_modes", "2"),
            new PersoProfile("zone_a_b_c", "all_modes", "3"),
            new PersoProfile("zone_a_b_c_d", "all_modes", "4"),
            new PersoProfile("zone_b", "all_modes", "2"),
            new PersoProfile("zone_b_c", "all_modes", "3"),
            new PersoProfile("zone_b_c_d", "all_modes", "4"),
            new PersoProfile("zone_c", "all_modes", "3"),
            new PersoProfile("zone_c_d", "all_modes", "4"),
            new PersoProfile("zone_d", "all_modes", "6"),
            new PersoProfile("zone_a", "bus", "1"),
            new PersoProfile("zone_a_b", "bus", "5"),
            new PersoProfile("zone_a_b_c", "bus", "5"),
            new PersoProfile("zone_a_b_c_d", "bus", "4"),
            new PersoProfile("zone_b", "bus", "5"),
            new PersoProfile("zone_b_c", "bus", "5"),
            new PersoProfile("zone_b_c_d", "bus", "6"),
            new PersoProfile("zone_c", "bus", "5"),
            new PersoProfile("zone_c_d", "bus", "6"),
            new PersoProfile("zone_d", "bus", "6"),
    };

    public static PersoProfile[] persoProfiles() {
        PersoProfile[] copy = new PersoProfile[PERSO.length];
        System.arraycopy(PERSO, 0, copy, 0, PERSO.length);
        return copy;
    }

    public static String persoFor(String zones, String category) {
        if (zones == null || category == null) return null;
        for (PersoProfile p : PERSO) {
            if (p.zones.equalsIgnoreCase(zones) && p.category.equalsIgnoreCase(category)) {
                return p.perso;
            }
        }
        return null;
    }

    /** Zones inferred from a product name, e.g. "All modes A" -> zone_a. */
    public static String zonesFromProductName(String name) {
        if (name == null) return null;
        String s = normalize(name);
        if (containsAny(s, "a_b_c_d", "abcd", "a b c d", "a/b/c/d", "a,b,c,d")) {
            return "zone_a_b_c_d";
        }
        if (containsAny(s, "a_b_c", "abc", "a b c", "a/b/c", "a,b,c")) return "zone_a_b_c";
        if (containsAny(s, "b_c_d", "bcd", "b c d", "b/c/d", "b,c,d")) return "zone_b_c_d";
        if (containsAny(s, "a_b", "ab", "a b", "a/b", "a,b")) return "zone_a_b";
        if (containsAny(s, "b_c", "bc", "b c", "b/c", "b,c")) return "zone_b_c";
        if (containsAny(s, "c_d", "cd", "c d", "c/d", "c,d")) return "zone_c_d";
        if (containsAny(s, "zone a", "zone_a", "modes a", "mode a", "zone-a")) return "zone_a";
        if (containsAny(s, "zone b", "zone_b", "modes b", "mode b", "zone-b")) return "zone_b";
        if (containsAny(s, "zone c", "zone_c", "modes c", "mode c", "zone-c")) return "zone_c";
        if (containsAny(s, "zone d", "zone_d", "modes d", "mode d", "zone-d")) return "zone_d";
        return null;
    }

    /** Transport category inferred from a product name. */
    public static String categoryFromProductName(String name) {
        if (name == null) return null;
        String s = normalize(name);
        if (s.contains("bus")) return "bus";
        if (s.contains("all mode") || s.contains("tous modes") || s.contains("all-mode")) {
            return "all_modes";
        }
        return null;
    }

    private static String normalize(String s) {
        String n = s.toLowerCase(Locale.US)
                .replace('é', 'e')
                .replace('è', 'e')
                .replace('à', 'a');
        return n;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Misc helpers
    // ------------------------------------------------------------------

    public static String hex(byte[] data) {
        if (data == null) return "";
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        }
        return sb.toString();
    }

    /** Colon-separated byte string (e.g. an NXP UID). */
    public static String colonHex(byte[] data) {
        if (data == null) return "";
        StringBuilder sb = new StringBuilder(data.length * 3);
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format(Locale.US, "%02X", data[i] & 0xFF));
        }
        return sb.toString();
    }

    public static String hex(byte[] data, int max) {
        if (data == null) return "";
        if (data.length <= max) return hex(data);
        byte[] part = new byte[max];
        System.arraycopy(data, 0, part, 0, max);
        return hex(part) + "...(" + data.length + " bytes)";
    }

    public static String ascii(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (byte b : data) {
            int v = b & 0xFF;
            sb.append(v >= 32 && v < 127 ? (char) v : '.');
        }
        return sb.toString();
    }

    public static int unsigned(byte[] data) {
        int v = 0;
        for (byte b : data) v = (v << 8) | (b & 0xFF);
        return v;
    }

    private static String indent(int depth) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) sb.append("  ");
        return sb.toString();
    }
}
