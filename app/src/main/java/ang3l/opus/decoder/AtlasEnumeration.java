package ang3l.opus.decoder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * FCI/FCP-driven enumeration model for OPUS / Calypso cards (G20).
 *
 * <p>This class is deliberately free of Android imports so the FCI parser,
 * the record planner, the status-word classifier and the decode router can be
 * exercised by plain-JVM tests:
 *
 * <pre>
 *   app/src/test/java/ang3l/opus/decoder/AtlasEnumerationTest.java
 * </pre>
 *
 * <p>The layout follows {@code docs/atlas/06-atr-fci.md} and the Calypso
 * proprietary FCI payload (tag {@code 85}) already expanded by
 * {@link AtlasCatalog#parseTlv(byte[])}.  When a tag is absent or a length is
 * inconsistent the value stays {@code -1} and a note is recorded; nothing is
 * guessed.
 */
public final class AtlasEnumeration {

    private AtlasEnumeration() {
    }

    /** Size of one READ BINARY chunk. */
    public static final int BINARY_CHUNK = 0x80;
    /** Hard cap used when the FCI does not give a record count. */
    public static final int MAX_RECORDS = 16;

    /** Known DF containers used to start the tree walk. */
    private static final int[] DF_CANDIDATES = {0x3F00, 0x3F02, 0x2000};

    // ------------------------------------------------------------------
    // File type / status
    // ------------------------------------------------------------------

    /** ISO file descriptor low nibble, or a DF. */
    public enum FileType {
        TRANSPARENT,
        FIXED_RECORD,
        VARIABLE_RECORD,
        CYCLIC_RECORD,
        DF,
        UNKNOWN;

        public boolean isRecord() {
            return this == FIXED_RECORD || this == VARIABLE_RECORD || this == CYCLIC_RECORD;
        }

        public String label() {
            switch (this) {
                case TRANSPARENT: return "transparent EF";
                case FIXED_RECORD: return "fixed-record EF";
                case VARIABLE_RECORD: return "variable-record EF";
                case CYCLIC_RECORD: return "cyclic-record EF";
                case DF: return "DF";
                default: return "unknown file type";
            }
        }
    }

    /** Outcome of one SELECT/READ probe, with the SW classes called out. */
    public enum Status {
        FOUND,
        EMPTY,
        INVALIDATED,
        NOT_FOUND,
        CONDITIONS,
        RECORD_NOT_FOUND,
        WRONG_PARAMETERS,
        NOT_SUPPORTED,
        TIMEOUT,
        TAG_LOST,
        IO_ERROR,
        DF_SKIPPED,
        NOT_READ,
        UNKNOWN;

        public String label() {
            switch (this) {
                case FOUND: return "success";
                case EMPTY: return "empty / no data";
                case INVALIDATED: return "invalidated (6283)";
                case NOT_FOUND: return "file/application not found (6A82)";
                case CONDITIONS: return "conditions of use not satisfied (6985)";
                case RECORD_NOT_FOUND: return "record not found (6A83)";
                case WRONG_PARAMETERS: return "wrong P1/P2 or Le (6A86/6B00/6Cxx)";
                case NOT_SUPPORTED: return "function/CLA/INS not supported";
                case TIMEOUT: return "probe timeout";
                case TAG_LOST: return "tag lost";
                case IO_ERROR: return "I/O error";
                case DF_SKIPPED: return "DF (directory), no EF data read";
                case NOT_READ: return "not read";
                default: return "unknown status";
            }
        }
    }

    public static int statusWord(byte[] response) {
        if (response == null || response.length < 2) return -1;
        return ((response[response.length - 2] & 0xFF) << 8)
                | (response[response.length - 1] & 0xFF);
    }

    /** Data bytes without the trailing status word (never null). */
    public static byte[] dataOnly(byte[] response) {
        if (response == null || response.length == 0) return new byte[0];
        if (response.length >= 2 && looksLikeSw(statusWord(response))) {
            return Arrays.copyOf(response, response.length - 2);
        }
        return response.clone();
    }

    /** A status word must start with a real ISO/Calypso SW class. */
    public static boolean looksLikeSw(int sw) {
        if (sw < 0) return false;
        if (sw == 0x9000) return true;
        int cls = (sw >> 8) & 0xFF;
        return cls == 0x61 || cls == 0x62 || cls == 0x63 || cls == 0x64
                || cls == 0x65 || cls == 0x66 || cls == 0x67 || cls == 0x68
                || cls == 0x69 || cls == 0x6A || cls == 0x6B || cls == 0x6C
                || cls == 0x6D || cls == 0x6E || cls == 0x6F;
    }

    public static boolean isSuccess(byte[] response) {
        return response != null && response.length >= 2
                && (statusWord(response) == 0x9000 || statusWord(response) == 0x6283);
    }

    /** Warning SWs 62xx still carry data (e.g. 6283 end-of-file). */
    public static boolean isWarningWithData(int sw) {
        return (sw & 0xFF00) == 0x6200;
    }

    public static Status statusFromSw(int sw) {
        if (sw == 0x9000) return Status.FOUND;
        if (sw == 0x6283) return Status.INVALIDATED;
        if (sw == 0x6A82) return Status.NOT_FOUND;
        if (sw == 0x6985) return Status.CONDITIONS;
        if (sw == 0x6A83) return Status.RECORD_NOT_FOUND;
        if (sw == 0x6A86 || sw == 0x6B00 || (sw & 0xFF00) == 0x6C00) {
            return Status.WRONG_PARAMETERS;
        }
        if (sw == 0x6D00 || sw == 0x6E00 || sw == 0x6A81) return Status.NOT_SUPPORTED;
        return Status.UNKNOWN;
    }

    /** Map an Android/IsoDep I/O failure to TIMEOUT / TAG_LOST / IO_ERROR. */
    public static Status statusFromIo(boolean tagLost, String message) {
        if (tagLost) return Status.TAG_LOST;
        if (message != null) {
            String m = message.toLowerCase(Locale.US);
            if (m.contains("timeout") || m.contains("timed out") || m.contains("time out")
                    || m.contains("no response")) {
                return Status.TIMEOUT;
            }
        }
        return Status.IO_ERROR;
    }

    public static String statusText(int sw) {
        if (sw < 0) return "no status word";
        String name = AtlasCatalog.swName(sw);
        return String.format(Locale.US, "%04X%s", sw,
                name == null ? "" : " (" + name + ")");
    }

    // ------------------------------------------------------------------
    // FCI / FCP parsing
    // ------------------------------------------------------------------

    /** Parsed SELECT FCI/FCP response.  Missing values are -1. */
    public static final class Fcp {
        public final byte[] raw;
        public final boolean parsed;
        public final boolean fciTemplate;
        public final boolean fcpTemplate;
        public final int fid;
        public final int sfi;
        public final int descriptor;
        public final FileType type;
        public final int recordCount;
        public final int recordLength;
        public final int fileSize;
        public final int lifeCycle;
        public final byte[] aid;
        public final byte[] accessConditions;
        public final List<String> notes = new ArrayList<>();

        Fcp(byte[] raw, boolean parsed, boolean fciTemplate, boolean fcpTemplate,
            int fid, int sfi, int descriptor, FileType type, int recordCount,
            int recordLength, int fileSize, int lifeCycle, byte[] aid,
            byte[] accessConditions) {
            this.raw = raw;
            this.parsed = parsed;
            this.fciTemplate = fciTemplate;
            this.fcpTemplate = fcpTemplate;
            this.fid = fid;
            this.sfi = sfi;
            this.descriptor = descriptor;
            this.type = type;
            this.recordCount = recordCount;
            this.recordLength = recordLength;
            this.fileSize = fileSize;
            this.lifeCycle = lifeCycle;
            this.aid = aid;
            this.accessConditions = accessConditions;
        }

        public boolean isDf() {
            return type == FileType.DF;
        }

        public boolean hasRecordInfo() {
            return recordCount > 0 || recordLength > 0;
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append(type == null ? "unknown" : type.label());
            if (fid >= 0) sb.append(" FID=").append(String.format(Locale.US, "%04X", fid));
            if (sfi >= 0) sb.append(" SFI=").append(String.format(Locale.US, "%02X", sfi));
            if (fileSize >= 0) sb.append(" size=").append(fileSize);
            if (recordCount >= 0) sb.append(" recCount=").append(recordCount);
            if (recordLength >= 0) sb.append(" recLen=").append(recordLength);
            if (lifeCycle >= 0) sb.append(" life=")
                    .append(String.format(Locale.US, "%02X", lifeCycle));
            if (aid != null && aid.length > 0) {
                sb.append(" aid=").append(AtlasCatalog.hex(aid));
            }
            if (!parsed) sb.append(" (no parseable FCI)");
            return sb.toString();
        }
    }

    private static final Fcp EMPTY_FCP = new Fcp(new byte[0], false, false, false,
            -1, -1, -1, FileType.UNKNOWN, -1, -1, -1, -1, null, null);

    public static Fcp emptyFcp() {
        return EMPTY_FCP;
    }

    /**
     * Parse a SELECT response (with or without the trailing SW) into the
     * fields needed to plan reads.  A response that is only a Calypso tag
     * {@code 85} payload is accepted too.
     */
    public static Fcp parseFci(byte[] response) {
        return parseFci(response, -1);
    }

    /**
     * Parse a SELECT response with the FID known from the walk.
     *
     * <p>The Calypso ticket EFs {@code 0x202A-0x202F} report the DF
     * descriptor {@code 0x08}, but the normal reader selects them and reads
     * record 1.  When the walk knows the FID, treat those known ticket EFs as
     * fixed-record EFs so the deep scan does not skip them.
     */
    public static Fcp parseFci(byte[] response, int knownFid) {
        byte[] data = dataOnly(response);
        if (data.length == 0) return EMPTY_FCP;

        Map<Integer, byte[]> tags = new LinkedHashMap<>();
        boolean[] truncated = {false};
        collectTags(data, 0, data.length, tags, 0, truncated);

        boolean fci = tags.containsKey(0x6F) || tags.containsKey(0x61);
        boolean fcpTemplate = tags.containsKey(0x62);
        if (tags.isEmpty()) {
            Fcp empty = new Fcp(data, data.length > 0, false, false,
                    -1, -1, -1, FileType.UNKNOWN, -1, -1, -1, -1, null, null);
            if (truncated[0]) {
                empty.notes.add("TLV length runs past the FCI buffer; raw kept");
            }
            return empty;
        }

        int fid = -1;
        byte[] f = tags.get(0x83);
        if (f != null && f.length == 2) fid = unsigned(f);

        int sfi = -1;
        byte[] s = tags.get(0x8A);
        if (s != null && s.length >= 1) sfi = s[0] & 0xFF;

        int descriptor = -1;
        byte[] d = tags.get(0x82);
        if (d != null && d.length >= 1) descriptor = d[0] & 0xFF;

        int fileSize = -1;
        byte[] size = tags.get(0x80);
        if (size != null && size.length > 0 && size.length <= 4) fileSize = unsigned(size);
        if (fileSize < 0) {
            byte[] size81 = tags.get(0x81);
            if (size81 != null && size81.length > 0 && size81.length <= 4) {
                fileSize = unsigned(size81);
            }
        }

        int recordCount = -1;
        int recordLength = -1;
        byte[] cal = tags.get(0x85);
        if (cal != null && cal.length > 0) {
            // Calypso proprietary FCI:
            //   0 SFI, 1 AC length, 2 descriptor,
            //   3 size-hi / record length, 4 size-mid / record count, 5 size-lo.
            if (sfi < 0) {
                int calSfi = cal[0] & 0x1F;
                if (calSfi != 0) sfi = calSfi;
            }
            if (descriptor < 0 && cal.length > 2) descriptor = cal[2] & 0xFF;
            FileType calType = typeOfDescriptor(descriptor);
            if (calType.isRecord() && cal.length >= 5) {
                if (cal[3] != 0) recordLength = cal[3] & 0xFF;
                if (cal[4] != 0) recordCount = cal[4] & 0xFF;
            } else if (calType == FileType.TRANSPARENT && fileSize < 0 && cal.length >= 6) {
                int v = ((cal[3] & 0xFF) << 16) | ((cal[4] & 0xFF) << 8) | (cal[5] & 0xFF);
                if (v != 0) fileSize = v;
            }
        }

        int lifeCycle = -1;
        byte[] life = tags.get(0x88);
        if (life != null && life.length > 0) lifeCycle = life[0] & 0xFF;

        byte[] aid = tags.get(0x84);
        if (aid == null) aid = tags.get(0x4F);
        byte[] ac = tags.get(0x86);

        FileType type = typeOfDescriptor(descriptor);
        int effectiveFid = knownFid >= 0 ? knownFid : fid;
        if (isKnownTicketFid(effectiveFid)
                && (descriptor == 0x08 || type == FileType.DF)) {
            // 0x202A-0x202F are ticket EFs whose Calypso FCI uses the DF
            // descriptor 0x08.  The normal reader selects them and reads
            // record 1; the deep scan must not skip them as directories.
            type = FileType.FIXED_RECORD;
            if (recordLength <= 0 && cal != null && cal.length >= 5 && cal[3] != 0) {
                recordLength = cal[3] & 0xFF;
            }
            if (recordCount <= 0 && cal != null && cal.length >= 5 && cal[4] != 0) {
                recordCount = cal[4] & 0xFF;
            }
            if (recordCount <= 0) recordCount = 1;
        }
        // A 6F/61 FCI with a DF name but no FCP template is a DF even when the
        // profile omits the explicit 0x82 descriptor.
        if (type == FileType.UNKNOWN && fci && !fcpTemplate && aid != null && aid.length > 0) {
            type = FileType.DF;
        }

        if (type.isRecord()) {
            if (fileSize < 0 && recordCount > 0 && recordLength > 0) {
                fileSize = recordCount * recordLength;
            }
            if (recordCount <= 0 && recordLength > 0 && fileSize > 0) {
                recordCount = fileSize / recordLength;
            }
            if (recordLength <= 0 && recordCount > 0 && fileSize > 0) {
                recordLength = fileSize / recordCount;
            }
        }

        Fcp fcp = new Fcp(data, true, fci, fcpTemplate, fid, sfi, descriptor, type,
                recordCount, recordLength, fileSize, lifeCycle, aid, ac);

        if (cal != null && cal.length != 23) {
            fcp.notes.add(String.format(Locale.US,
                    "Calypso FCI tag 85 is %d bytes (expected 23); record fields kept raw",
                    cal.length));
        }
        if (truncated[0]) fcp.notes.add("TLV length runs past the FCI buffer; raw kept");
        for (Map.Entry<Integer, byte[]> e : tags.entrySet()) {
            int tag = e.getKey();
            if (AtlasCatalog.tlvTagName(tag) == null) {
                fcp.notes.add(String.format(Locale.US,
                        "unknown FCI tag 0x%04X (%d bytes)", tag, e.getValue().length));
            }
        }
        if (descriptor >= 0 && type == FileType.UNKNOWN) {
            fcp.notes.add(String.format(Locale.US,
                    "descriptor 0x%02X has no recovered EF/DF type", descriptor));
        }
        return fcp;
    }

    /** Calypso ticket EFs 0x202A-0x202F; their FCI reports descriptor 0x08. */
    public static boolean isKnownTicketFid(int fid) {
        return fid >= 0x202A && fid <= 0x202F;
    }

    private static FileType typeOfDescriptor(int descriptor) {
        if (descriptor < 0) return FileType.UNKNOWN;
        switch (descriptor & 0x0F) {
            case 0x01: return FileType.TRANSPARENT;
            case 0x02: return FileType.FIXED_RECORD;
            case 0x04: return FileType.VARIABLE_RECORD;
            case 0x06: return FileType.CYCLIC_RECORD;
            case 0x08:
            case 0x09: return FileType.DF;
            default: return FileType.UNKNOWN;
        }
    }

    private static boolean isConstructedTag(int tag) {
        return tag == 0x61 || tag == 0x6F || tag == 0x62 || tag == 0xA5
                || tag == 0xBF0C || tag == 0x53 || tag == 0x70 || tag == 0xC0;
    }

    private static void collectTags(byte[] d, int pos, int end,
                                    Map<Integer, byte[]> out, int depth,
                                    boolean[] truncated) {
        if (depth > 8) return;
        while (pos < end) {
            int tag = d[pos++] & 0xFF;
            if ((tag & 0x1F) == 0x1F) {
                if (pos >= end) { truncated[0] = true; return; }
                tag = (tag << 8) | (d[pos++] & 0xFF);
            }
            if (pos >= end) { truncated[0] = true; return; }
            int lenByte = d[pos++] & 0xFF;
            int len;
            if (lenByte <= 0x7F) {
                len = lenByte;
            } else {
                int n = lenByte & 0x7F;
                if (n == 0 || n > 3 || pos + n > end) { truncated[0] = true; return; }
                len = 0;
                for (int i = 0; i < n; i++) len = (len << 8) | (d[pos++] & 0xFF);
            }
            if (len < 0 || pos + len > end) { truncated[0] = true; return; }
            byte[] value = Arrays.copyOfRange(d, pos, pos + len);
            if (!out.containsKey(tag)) out.put(tag, value);
            if (isConstructedTag(tag)) {
                collectTags(d, pos, pos + len, out, depth + 1, truncated);
            }
            pos += len;
        }
    }

    /** Collect every occurrence of a tag (used for the EF-list directory). */
    private static void collectAll(byte[] d, int pos, int end, int wanted,
                                   List<byte[]> out, int depth) {
        if (depth > 8) return;
        while (pos < end) {
            int tag = d[pos++] & 0xFF;
            if ((tag & 0x1F) == 0x1F) {
                if (pos >= end) return;
                tag = (tag << 8) | (d[pos++] & 0xFF);
            }
            if (pos >= end) return;
            int lenByte = d[pos++] & 0xFF;
            int len;
            if (lenByte <= 0x7F) {
                len = lenByte;
            } else {
                int n = lenByte & 0x7F;
                if (n == 0 || n > 3 || pos + n > end) return;
                len = 0;
                for (int i = 0; i < n; i++) len = (len << 8) | (d[pos++] & 0xFF);
            }
            if (len < 0 || pos + len > end) return;
            if (tag == wanted) out.add(Arrays.copyOfRange(d, pos, pos + len));
            if (isConstructedTag(tag)) {
                collectAll(d, pos, pos + len, wanted, out, depth + 1);
            }
            pos += len;
        }
    }

    // ------------------------------------------------------------------
    // Directory (EF list) parsing
    // ------------------------------------------------------------------

    /**
     * Conservative FID extraction from the EF-list format documented for GET
     * DATA tags {@code C0}/{@code C1}.  Only 2-byte {@code C1} values (or a
     * {@code C1} value whose first two bytes look like a FID) are accepted;
     * unknown layouts produce an empty list instead of guessed FIDs.
     */
    public static List<Integer> parseDirectoryFids(byte[] data) {
        Set<Integer> fids = new LinkedHashSet<>();
        byte[] d = dataOnly(data);
        if (d.length == 0) return new ArrayList<>();
        List<byte[]> entries = new ArrayList<>();
        collectAll(d, 0, d.length, 0xC1, entries, 0);
        for (byte[] e : entries) {
            int fid = fidFromDirectoryEntry(e);
            if (fid >= 0) fids.add(fid);
        }
        // No C1 entries: return empty rather than interpreting arbitrary raw
        // directory bytes as FIDs (the format is not confirmed).
        return new ArrayList<>(fids);
    }

    private static int fidFromDirectoryEntry(byte[] entry) {
        if (entry == null) return -1;
        if (entry.length == 2) {
            int fid = ((entry[0] & 0xFF) << 8) | (entry[1] & 0xFF);
            return isPlausibleFid(fid) ? fid : -1;
        }
        if (entry.length >= 3) {
            int fid = ((entry[0] & 0xFF) << 8) | (entry[1] & 0xFF);
            if (isPlausibleFid(fid)) return fid;
        }
        return -1;
    }

    private static boolean isPlausibleFid(int fid) {
        if (fid <= 0 || fid == 0xFFFF) return false;
        int hi = (fid >> 8) & 0xFF;
        return hi == 0x00 || hi == 0x20 || hi == 0x3F
                || (hi >= 0x3C && hi <= 0x8C);
    }

    public static int[] knownDfCandidates() {
        return DF_CANDIDATES.clone();
    }

    // ------------------------------------------------------------------
    // Read planning
    // ------------------------------------------------------------------

    /** One READ BINARY / READ RECORD operation produced from an FCP. */
    public static final class ReadOp {
        public enum Kind { BINARY, RECORD }

        public final Kind kind;
        public final int record;
        public final int offset;
        public final int length;
        public final int sfi;

        ReadOp(Kind kind, int record, int offset, int length, int sfi) {
            this.kind = kind;
            this.record = record;
            this.offset = offset;
            this.length = length;
            this.sfi = sfi;
        }

        public String label() {
            if (kind == Kind.BINARY) {
                return String.format(Locale.US, "READ BINARY off=0x%04X len=%d",
                        offset, length);
            }
            if (sfi > 0) {
                return String.format(Locale.US, "READ RECORD %d SFI 0x%02X",
                        record, sfi);
            }
            return "READ RECORD " + record + " (current EF)";
        }
    }

    /** Ordered read plan for one file. */
    public static final class Plan {
        public final List<ReadOp> ops = new ArrayList<>();
        public final String note;
        public final int expectedBytes;

        Plan(String note, int expectedBytes) {
            this.note = note;
            this.expectedBytes = expectedBytes;
        }

        public boolean isEmpty() {
            return ops.isEmpty();
        }
    }

    public static Plan planReads(Fcp fcp, int maxRecords) {
        if (fcp == null || !fcp.parsed) {
            return new Plan("no parseable FCI; the caller must probe binary/record", -1);
        }
        if (fcp.isDf()) {
            return new Plan("DF: directory container, no EF data to read", 0);
        }
        if (fcp.type == FileType.TRANSPARENT) {
            int size = fcp.fileSize;
            Plan plan = new Plan(size < 0 ? "transparent size unknown; one chunk probe"
                    : "transparent EF: READ BINARY", size);
            if (size <= 0) {
                plan.ops.add(new ReadOp(ReadOp.Kind.BINARY, -1, 0, BINARY_CHUNK, fcp.sfi));
                return plan;
            }
            int offset = 0;
            while (offset < size) {
                int len = Math.min(BINARY_CHUNK, size - offset);
                plan.ops.add(new ReadOp(ReadOp.Kind.BINARY, -1, offset, len, fcp.sfi));
                offset += len;
            }
            return plan;
        }
        if (fcp.type.isRecord()) {
            int limit = maxRecords <= 0 ? MAX_RECORDS : maxRecords;
            int count = fcp.recordCount > 0 ? Math.min(fcp.recordCount, limit) : limit;
            StringBuilder note = new StringBuilder();
            note.append(fcp.type.label()).append(": READ RECORD 1..").append(count);
            if (fcp.recordCount <= 0) {
                note.append(" (count not in FCI; bounded probe)");
            } else if (fcp.recordCount > limit) {
                note.append(" (").append(fcp.recordCount).append(" in FCI, capped at ")
                        .append(limit).append(")");
            }
            Plan plan = new Plan(note.toString(), -1);
            for (int rec = 1; rec <= count; rec++) {
                plan.ops.add(new ReadOp(ReadOp.Kind.RECORD, rec, -1, -1, fcp.sfi));
            }
            return plan;
        }
        if (fcp.fileSize > 0) {
            Plan plan = new Plan("unknown descriptor but file size is known; READ BINARY", fcp.fileSize);
            int offset = 0;
            while (offset < fcp.fileSize) {
                int len = Math.min(BINARY_CHUNK, fcp.fileSize - offset);
                plan.ops.add(new ReadOp(ReadOp.Kind.BINARY, -1, offset, len, fcp.sfi));
                offset += len;
            }
            return plan;
        }
        return new Plan("unknown descriptor and size; the caller must probe", -1);
    }

    /** Plan used when SELECT returned 9000 but no FCI/FCP at all. */
    public static Plan planFallbackProbe(int maxRecords) {
        int limit = maxRecords <= 0 ? 4 : maxRecords;
        Plan plan = new Plan("no FCI; probe READ BINARY then READ RECORD 1.." + limit, -1);
        plan.ops.add(new ReadOp(ReadOp.Kind.BINARY, -1, 0, BINARY_CHUNK, -1));
        for (int rec = 1; rec <= limit; rec++) {
            plan.ops.add(new ReadOp(ReadOp.Kind.RECORD, rec, -1, -1, -1));
        }
        return plan;
    }

    // ------------------------------------------------------------------
    // Structured per-file result
    // ------------------------------------------------------------------

    /** One raw record/byte chunk read from a file. */
    public static final class RecordEntry {
        public final int record;      // 1-based; 0 for a READ BINARY chunk
        public final byte[] data;
        public final int statusWord;

        RecordEntry(int record, byte[] data, int statusWord) {
            this.record = record;
            this.data = data == null ? new byte[0] : data;
            this.statusWord = statusWord;
        }

        public Status status() {
            return statusWord < 0 ? Status.NOT_READ : statusFromSw(statusWord);
        }

        public String hex(int max) {
            return AtlasCatalog.hex(data, max);
        }
    }

    /** Everything captured for one candidate file. */
    public static final class FileReport {
        public final int fid;          // -1 for an SFI-only read-rule file
        public int sfi;                // -1 when the FCI did not provide one
        public final String source;    // "FID", "read-rule", "directory"
        public byte[] fci;
        public Fcp fcp;
        public FileType type = FileType.UNKNOWN;
        public int statusWord = -1;
        public Status status = Status.NOT_READ;
        public String role = "unknown (not in the recovered map)";
        public int recordCount = -1;
        public int recordLength = -1;
        public int fileSize = -1;
        public String decodeSummary;
        public String ioDetail;
        public final List<RecordEntry> records = new ArrayList<>();
        public final List<String> notes = new ArrayList<>();

        public FileReport(int fid, int sfi, String source) {
            this.fid = fid;
            this.sfi = sfi;
            this.source = source == null ? "FID" : source;
        }

        public void setFcp(Fcp fcp) {
            if (fcp == null) return;
            this.fcp = fcp;
            this.type = fcp.type;
            this.recordCount = fcp.recordCount;
            this.recordLength = fcp.recordLength;
            this.fileSize = fcp.fileSize;
            if (fcp.sfi >= 0 && this.sfi < 0) {
                this.sfi = fcp.sfi;
            }
        }

        public void addRecord(int record, byte[] data, int statusWord) {
            records.add(new RecordEntry(record, data, statusWord));
        }

        public int readRecordCount() {
            int n = 0;
            for (RecordEntry r : records) if (r.data.length > 0) n++;
            return n;
        }

        public boolean isDf() {
            return type == FileType.DF;
        }

        public String label() {
            String id = fid >= 0
                    ? String.format(Locale.US, "FID 0x%04X", fid)
                    : String.format(Locale.US, "SFI 0x%02X", sfi);
            return id + " [" + source + "]";
        }

        public String notCapturedReason() {
            switch (status) {
                case NOT_FOUND:
                    return "not captured: SELECT returned 6A82 (file/application not found)";
                case CONDITIONS:
                    return "not captured: SELECT/READ returned 6985 (conditions of use not satisfied)";
                case RECORD_NOT_FOUND:
                    return "not captured: READ returned 6A83 (record not found)";
                case INVALIDATED:
                    return "not captured: file is invalidated (6283)";
                case TIMEOUT:
                    return "not captured: probe timed out" + detail();
                case TAG_LOST:
                    return "not captured: tag was lost during the probe" + detail();
                case IO_ERROR:
                    return "not captured: I/O error" + detail();
                case DF_SKIPPED:
                    return "not captured: DF/directory was traversed, not read as an EF";
                case NOT_SUPPORTED:
                    return "not captured: card does not support the command (6D00/6E00/6A81)";
                case WRONG_PARAMETERS:
                    return "not captured: wrong P1/P2/Le (6A86/6B00/6Cxx)";
                case NOT_READ:
                    return "not captured: probe budget exhausted or aborted before it ran";
                default:
                    break;
            }
            if (records.isEmpty()) {
                return "selected but no data record/bytes were returned";
            }
            return "captured " + readRecordCount() + " record(s)";
        }

        private String detail() {
            return ioDetail == null || ioDetail.isEmpty() ? "" : " (" + ioDetail + ")";
        }

        /** One compact line used by the enumeration summary and the Atlas view. */
        public String line() {
            StringBuilder sb = new StringBuilder();
            sb.append(label());
            if (sfi >= 0) sb.append(" SFI 0x").append(String.format(Locale.US, "%02X", sfi));
            sb.append("  ").append(type.label());
            if (statusWord >= 0) sb.append("  SW ").append(statusText(statusWord));
            if (fid >= 0 && fcp != null && fcp.fid >= 0 && fcp.fid != fid) {
                sb.append("  FCI-FID 0x").append(String.format(Locale.US, "%04X", fcp.fid));
            }
            if (recordCount >= 0) sb.append("  rec ").append(recordCount);
            if (recordLength >= 0) sb.append("x").append(recordLength);
            if (fileSize >= 0) sb.append("  size ").append(fileSize);
            sb.append("  read=").append(readRecordCount());
            sb.append("  role=").append(role);
            sb.append("  -> ").append(status.label());
            return sb.toString();
        }

        /** Multi-line block with FCI, records and decode summary. */
        public String block() {
            StringBuilder sb = new StringBuilder();
            sb.append(line()).append('\n');
            if (fci != null && fci.length > 0) {
                sb.append("  fci: ").append(AtlasCatalog.hex(fci, 64)).append('\n');
            }
            if (fcp != null) {
                sb.append("  fcp: ").append(fcp.describe()).append('\n');
                for (String note : fcp.notes) sb.append("  fcp note: ").append(note).append('\n');
            }
            for (RecordEntry r : records) {
                sb.append("  ").append(r.record <= 0 ? "binary" : "rec " + r.record)
                        .append(" [").append(r.data.length).append("] SW ")
                        .append(statusText(r.statusWord)).append(" : ")
                        .append(r.hex(48)).append('\n');
            }
            if (records.isEmpty()) {
                sb.append("  ").append(notCapturedReason()).append('\n');
            }
            if (decodeSummary != null && !decodeSummary.isEmpty()) {
                sb.append("  decode: ").append(decodeSummary).append('\n');
            }
            for (String note : notes) sb.append("  note: ").append(note).append('\n');
            return sb.toString();
        }
    }

    // ------------------------------------------------------------------
    // Role + decode router
    // ------------------------------------------------------------------

    /** FID/SFI role using the recovered catalog and read-rule map. */
    public static String roleFor(int fid, int sfi) {
        String name = null;
        if (fid >= 0) {
            AtlasCatalog.FileInfo info = AtlasCatalog.findFid(fid);
            if (info != null) name = info.name + " (0x"
                    + String.format(Locale.US, "%04X", fid) + ")";
        }
        String sfiRole = sfi >= 0 ? AtlasCatalog.readRuleRole(sfi) : null;
        if (name != null && sfiRole != null) return name + " / " + sfiRole;
        if (name != null) return name;
        if (sfiRole != null) return sfiRole;
        return "unknown (not in the recovered map)";
    }

    /**
     * Feed a discovered file into the G10 decoders.  Unknown roles stay raw
     * (the caller still stores every record).
     */
    public static String decodeKnown(int fid, int sfi, List<byte[]> records) {
        if (records == null || records.isEmpty()) return "raw only (no records)";
        if (fid == 0x0002) {
            return AtlasFiles.decodeIccSummary(records.get(0));
        }
        if (fid == 0x3F04 || fid == 0x2004) {
            return AtlasFiles.decodeSecurityLabel(records.get(0));
        }
        boolean environment = fid == 0x2001 || sfi == 0x07;
        boolean bcl = sfi == 0x1E;
        boolean events = fid == 0x2010 || sfi == 0x09;
        boolean counters = sfi == 0x19;
        boolean contracts = fid == 0x2020 || sfi == 0x08;
        if (environment) {
            AtlasFiles.Environment env = AtlasFiles.decodeEnvironment(records.get(0));
            StringBuilder sb = new StringBuilder("Environment");
            sb.append(" version=").append(env.version);
            sb.append(" network=").append(env.networkIdBcd());
            sb.append(" issuer=").append(env.applicationIssuerId);
            sb.append(" validityEndDays=").append(env.validityEndDays);
            sb.append(" profiles=").append(env.holderProfiles.size());
            if (env.truncated) sb.append(" TRUNCATED");
            return sb.toString();
        }
        if (bcl) {
            AtlasFiles.BestContractList b = AtlasFiles.decodeBestContractList(records.get(0));
            StringBuilder sb = new StringBuilder("BestContractList");
            sb.append(" size=").append(b.size);
            sb.append(" entries=").append(b.contracts.size());
            if (b.truncated) sb.append(" TRUNCATED");
            return sb.toString();
        }
        if (fid == 0x2030 || fid == 0x2040) {
            byte[] rec = records.get(0);
            if (rec.length > 0 && (rec[0] & 0xFF) == 0x4F) {
                AtlasFiles.BestContractList b = AtlasFiles.decodeBestContractList(rec);
                return "application data/BestContractList size=" + b.size
                        + " entries=" + b.contracts.size();
            }
            return "application data: " + rec.length + " bytes, raw "
                    + AtlasCatalog.hex(rec);
        }
        if (counters) {
            List<AtlasFiles.Counter> cs = AtlasFiles.decodeCounters(records.get(0));
            StringBuilder sb = new StringBuilder("Counters");
            for (int i = 0; i < cs.size(); i++) {
                sb.append(i == 0 ? ": " : "/");
                sb.append(cs.get(i).value);
            }
            return sb.toString();
        }
        if (events) {
            StringBuilder sb = new StringBuilder();
            int n = Math.min(records.size(), 4);
            for (int i = 0; i < n; i++) {
                AtlasFiles.EventLog ev = AtlasFiles.decodeEventLog(records.get(i));
                if (i > 0) sb.append("; ");
                sb.append("event").append(i + 1)
                        .append(" date=").append(ev.dateDays)
                        .append(" time=").append(ev.timeMinutes)
                        .append(" code=").append(ev.get("EventCode"));
                if (ev.truncated) sb.append(" TRUNCATED");
            }
            if (records.size() > n) sb.append("; +").append(records.size() - n).append(" more");
            return sb.toString();
        }
        if (contracts) {
            StringBuilder sb = new StringBuilder();
            int n = Math.min(records.size(), 4);
            for (int i = 0; i < n; i++) {
                AtlasContract.Fields f = AtlasContract.decode(records.get(i), null);
                if (i > 0) sb.append("; ");
                sb.append("contract").append(i + 1)
                        .append(" provider=").append(f.provider)
                        .append(" tariff=").append(f.tariff == null ? "?"
                                : String.format(Locale.US, "%04X", f.tariff))
                        .append(" status=").append(f.status);
                if (f.truncated) sb.append(" TRUNCATED");
            }
            if (records.size() > n) sb.append("; +").append(records.size() - n).append(" more");
            return sb.toString();
        }
        return "raw only (unknown role)";
    }

    // ------------------------------------------------------------------
    // Summary helpers
    // ------------------------------------------------------------------

    /** Structured JSON export of every captured file (G21.7). */
    public static String filesJson(List<FileReport> reports) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < reports.size(); i++) {
            FileReport r = reports.get(i);
            if (i > 0) sb.append(',');
            sb.append('{');
            sb.append("\"fid\":").append(r.fid);
            sb.append(",\"sfi\":").append(r.sfi);
            sb.append(",\"source\":\"").append(jsonEscape(r.source)).append('"');
            sb.append(",\"type\":\"").append(r.type.name()).append('"');
            sb.append(",\"status\":\"").append(r.status.name()).append('"');
            sb.append(",\"sw\":").append(r.statusWord);
            sb.append(",\"role\":\"").append(jsonEscape(r.role)).append('"');
            if (r.fci != null) {
                sb.append(",\"fci\":\"").append(AtlasCatalog.hex(r.fci)).append('"');
            }
            sb.append(",\"recordCount\":").append(r.recordCount);
            sb.append(",\"recordLength\":").append(r.recordLength);
            sb.append(",\"fileSize\":").append(r.fileSize);
            if (r.decodeSummary != null) {
                sb.append(",\"decode\":\"").append(jsonEscape(r.decodeSummary)).append('"');
            }
            sb.append(",\"records\":[");
            for (int j = 0; j < r.records.size(); j++) {
                RecordEntry e = r.records.get(j);
                if (j > 0) sb.append(',');
                sb.append('{');
                sb.append("\"record\":").append(e.record);
                sb.append(",\"sw\":").append(e.statusWord);
                sb.append(",\"hex\":\"").append(AtlasCatalog.hex(e.data)).append('"');
                sb.append('}');
            }
            sb.append("],\"notes\":[");
            for (int j = 0; j < r.notes.size(); j++) {
                if (j > 0) sb.append(',');
                sb.append('"').append(jsonEscape(r.notes.get(j))).append('"');
            }
            sb.append("]}");
        }
        sb.append(']');
        return sb.toString();
    }

    private static String jsonEscape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    public static String summary(List<FileReport> reports, int probes,
                                 boolean aborted, String abortReason) {
        int ef = 0, df = 0, records = 0;
        int found = 0, notFound = 0, conditions = 0, recordNotFound = 0;
        int invalidated = 0, timeouts = 0, io = 0, other = 0;
        for (FileReport r : reports) {
            if (r.isDf()) df++;
            else if (r.status == Status.FOUND || r.status == Status.EMPTY) ef++;
            records += r.readRecordCount();
            switch (r.status) {
                case FOUND:
                case EMPTY:
                    found++;
                    break;
                case NOT_FOUND:
                    notFound++;
                    break;
                case CONDITIONS:
                    conditions++;
                    break;
                case RECORD_NOT_FOUND:
                    recordNotFound++;
                    break;
                case INVALIDATED:
                    invalidated++;
                    break;
                case TIMEOUT:
                    timeouts++;
                    break;
                case TAG_LOST:
                case IO_ERROR:
                    io++;
                    break;
                case DF_SKIPPED:
                    break;
                default:
                    other++;
                    break;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US,
                "FCI enumeration: probes=%d files=%d (EF=%d DF=%d) records=%d; "
                        + "found=%d notFound=%d conditions=%d recordNotFound=%d "
                        + "invalidated=%d timeout=%d io=%d other=%d",
                probes, reports.size(), ef, df, records, found, notFound,
                conditions, recordNotFound, invalidated, timeouts, io, other));
        if (aborted) {
            sb.append("; ABORTED");
            if (abortReason != null && !abortReason.isEmpty()) {
                sb.append(": ").append(abortReason);
            }
        } else {
            sb.append("; completed");
        }
        return sb.toString();
    }

    public static String report(List<FileReport> reports, String summary,
                                boolean aborted, String abortReason) {
        StringBuilder sb = new StringBuilder();
        sb.append(summary).append('\n');
        if (aborted && abortReason != null && !abortReason.isEmpty()) {
            sb.append("abort reason: ").append(abortReason).append('\n');
        }
        sb.append('\n');
        for (FileReport r : reports) {
            sb.append(r.block());
            sb.append('\n');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Small helpers
    // ------------------------------------------------------------------

    private static int unsigned(byte[] b) {
        int v = 0;
        for (byte x : b) v = (v << 8) | (x & 0xFF);
        return v;
    }

    /** Candidate FIDs recovered from the card image + the app read rule. */
    public static List<Integer> knownEfCandidates() {
        Set<Integer> out = new LinkedHashSet<>();
        for (int fid : AtlasCatalog.knownFids()) {
            if (fid == 0x3F00 || fid == 0x3F02 || fid == 0x2000) continue;
            if (fid == 0x0502 || fid == 0x8630) continue; // short object IDs, not FIDs
            out.add(fid);
        }
        return new ArrayList<>(out);
    }

    /** Full bounded fallback sweep for an unrecognised card. */
    public static List<Integer> fallbackSweep() {
        Set<Integer> out = new LinkedHashSet<>();
        for (int fid = 0x0000; fid <= 0x00FF; fid++) out.add(fid);
        for (int fid = 0x1000; fid <= 0x107F; fid++) out.add(fid);
        for (int fid = 0x2000; fid <= 0x207F; fid++) out.add(fid);
        return new ArrayList<>(out);
    }
}
