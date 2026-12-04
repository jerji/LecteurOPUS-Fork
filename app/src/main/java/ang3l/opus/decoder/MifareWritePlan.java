package ang3l.opus.decoder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * G15.14 decode-before-write dry run for a MIFARE occasionnelle card.
 *
 * <p>This class is pure Java so the checks can run in host/JVM tests.  It
 * never blocks a write: it only reports what the planned page image would
 * change, which pages are write-protected by the NXP lock bytes, and which
 * bytes have unresolved semantics.  {@code WriteCardActivity} shows the
 * result as a warning/confirmation dialog.
 */
public final class MifareWritePlan {

    private MifareWritePlan() {
    }

    /** Dry-run result for one existing card and one planned page image. */
    public static final class Result {
        public final List<String> warnings = new ArrayList<>();
        public final List<Integer> changedPages = new ArrayList<>();
        public final List<Integer> lockedPages = new ArrayList<>();

        public int productNumber14 = -1;
        public int legacyProductCode = -1;
        public int ddvDays = -1;
        public int dluDays = -1;
        public String uidHex;
        public boolean uidBcc0Valid;
        public boolean uidBcc1Valid;
        public int existingTripRecords;

        public boolean hasWarnings() {
            return !warnings.isEmpty();
        }

        /** Multi-line message suitable for an AlertDialog. */
        public String summary() {
            StringBuilder sb = new StringBuilder();
            if (changedPages.isEmpty()) {
                sb.append("No page changes were encoded.\n");
            } else {
                sb.append("Changed pages: ").append(join(changedPages)).append('\n');
            }
            if (!lockedPages.isEmpty()) {
                sb.append("Locked pages (skipped): ").append(join(lockedPages)).append('\n');
            }
            if (uidHex != null) {
                sb.append("Card UID: ").append(uidHex)
                        .append(" | BCC0=").append(uidBcc0Valid ? "OK" : "MISMATCH")
                        .append(" BCC1=").append(uidBcc1Valid ? "OK" : "MISMATCH")
                        .append('\n');
            }
            if (productNumber14 >= 0) {
                sb.append("Existing FixedArea: product14=").append(productNumber14)
                        .append(" legacy16=0x")
                        .append(String.format(Locale.US, "%04X", legacyProductCode));
                if (ddvDays > 0 || dluDays > 0) {
                    sb.append(" DDV=").append(ddvDays > 0 ? ddvDays : "none")
                            .append(" DLU=").append(dluDays > 0 ? dluDays : "none");
                }
                sb.append('\n');
            }
            if (warnings.isEmpty()) {
                sb.append("\nNo unknown/reserved bytes would be overwritten.\n");
            } else {
                sb.append('\n');
                for (String warning : warnings) {
                    sb.append("WARN: ").append(warning).append('\n');
                }
            }
            sb.append("\nThe write is not blocked; review the warnings and confirm.");
            return sb.toString();
        }
    }

    public static Result analyze(byte[][] existing, byte[][] planned) {
        Result result = new Result();
        if (planned == null) {
            result.warnings.add("no planned page image");
            return result;
        }
        int pageCount = Math.max(16, Math.max(length(existing), length(planned)));

        byte[] ex2 = page(existing, 2);
        byte[] ex5 = page(existing, 5);
        byte[] ex6 = page(existing, 6);
        byte[] ex7 = page(existing, 7);
        byte[] new5 = page(planned, 5);
        byte[] new6 = page(planned, 6);
        byte[] new7 = page(planned, 7);

        boolean hasExisting = existing != null && existing.length >= 6;
        if (hasExisting) {
            result.productNumber14 = AtlasFiles.mifareProductNumber14(ex5);
            result.legacyProductCode = legacyProductCode(ex5);
            int ddv = AtlasFiles.mifareDdvDays(ex6);
            int dlu = AtlasFiles.mifareDluDays(ex6);
            result.ddvDays = ddv > 0 ? ddv : -1;
            result.dluDays = dlu > 0 ? dlu : -1;
            byte[] uid = AtlasFiles.mifareUid(existing);
            if (uid != null) result.uidHex = colonHex(uid);
            result.uidBcc0Valid = AtlasFiles.mifareBcc0Valid(existing);
            result.uidBcc1Valid = AtlasFiles.mifareBcc1Valid(existing);
        }

        boolean[] locked = AtlasFiles.mifareLockedPages(ex2);
        for (int i = 3; i < pageCount; i++) {
            if (i < locked.length && locked[i]) result.lockedPages.add(i);
        }

        for (int i = 0; i < pageCount; i++) {
            if (!Arrays.equals(page(existing, i), page(planned, i))) {
                result.changedPages.add(i);
            }
        }

        result.existingTripRecords = countTripRecords(existing);
        if (result.existingTripRecords > 0) {
            result.warnings.add("the card already holds "
                    + result.existingTripRecords
                    + " trip record(s); rewriting can invalidate them");
        }

        if (differs(existing, planned, 0, 2)) {
            result.warnings.add("identity/lock pages 0-2 differ from the card; "
                    + "they are write-protected and will be skipped");
        }

        if (hasExisting && ex5.length > 0 && new5.length > 0) {
            addFixedAreaWarnings(result, ex5, new5);
        }
        if (hasExisting && ex6.length > 0 && new6.length > 0) {
            int rawDdv = AtlasFiles.mifareDdvDays(new6);
            int rawDlu = AtlasFiles.mifareDluDays(new6);
            int newDdv = rawDdv > 0 ? rawDdv : -1;
            int newDlu = rawDlu > 0 ? rawDlu : -1;
            if (result.ddvDays != newDdv) {
                result.warnings.add("FixedArea DDV changes from " + result.ddvDays
                        + " to " + newDdv + " (1997-based days)");
            }
            if (result.dluDays != newDlu) {
                result.warnings.add("FixedArea DLU changes from " + result.dluDays
                        + " to " + newDlu + " (1997-based days)");
            }
        }
        if (ex7.length > 0 && new7.length > 0
                && !Arrays.equals(ex7, new7) && !allZero(ex7)) {
            result.warnings.add("page 7 certificate changes 0x"
                    + AtlasCatalog.hex(ex7) + " -> 0x" + AtlasCatalog.hex(new7)
                    + " (opaque 32-bit; cannot be verified offline)");
        }

        // Bytes whose meaning is not published: page 4, the page 10/14
        // card-level tail, and the page 11/15 keyed-MAC/nonce tail.
        addUnknownRangeWarning(result, existing, planned, 4, 0, 3,
                "page 4 (16-bit field, semantics unresolved)");
        addUnknownRangeWarning(result, existing, planned, 10, 2, 3,
                "page 10 card-level tail (15-bit value + per-slot bit)");
        addUnknownRangeWarning(result, existing, planned, 14, 2, 3,
                "page 14 card-level tail (15-bit value + per-slot bit)");
        addUnknownRangeWarning(result, existing, planned, 11, 2, 3,
                "page 11 tail (keyed MAC/nonce candidate)");
        addUnknownRangeWarning(result, existing, planned, 15, 2, 3,
                "page 15 tail (keyed MAC/nonce candidate)");

        byte[] oldP3 = page(existing, 3);
        byte[] newP3 = page(planned, 3);
        boolean oldSub = isSubscription(oldP3);
        boolean newSub = isSubscription(newP3);
        if (oldSub != newSub) {
            result.warnings.add("subscription marker changes ("
                    + oldSub + " -> " + newSub + ") on page 3");
        } else if (!oldSub && !allZero(oldP3) && !Arrays.equals(oldP3, newP3)) {
            result.warnings.add("page 3 ticket bitmap changes 0x"
                    + AtlasCatalog.hex(oldP3) + " -> 0x" + AtlasCatalog.hex(newP3));
        }

        return result;
    }

    /** Correct NXP lock map from page 2 (see AtlasFiles.mifareLockedPages). */
    public static boolean[] lockedPages(byte[] page2) {
        return AtlasFiles.mifareLockedPages(page2);
    }

    private static void addFixedAreaWarnings(Result result, byte[] old5, byte[] new5) {
        int oldProduct = AtlasFiles.mifareProductNumber14(old5);
        int newProduct = AtlasFiles.mifareProductNumber14(new5);
        if (oldProduct != newProduct) {
            result.warnings.add("FixedArea product changes from " + oldProduct
                    + " to " + newProduct + " (legacy 16-bit 0x"
                    + String.format(Locale.US, "%04X", legacyProductCode(old5))
                    + " -> 0x" + String.format(Locale.US, "%04X",
                    legacyProductCode(new5)) + ")");
        }
        int oldMask = AtlasFiles.readBits(old5, 0, 4);
        int newMask = AtlasFiles.readBits(new5, 0, 4);
        if (oldMask != newMask) {
            result.warnings.add("FixedArea mask changes from " + oldMask
                    + " to " + newMask);
        }
        int oldNetwork = AtlasFiles.mifareNetwork(old5);
        int newNetwork = AtlasFiles.mifareNetwork(new5);
        if (oldNetwork != newNetwork) {
            result.warnings.add("FixedArea network/issuer changes from "
                    + oldNetwork + " to " + newNetwork);
        }
        int oldSeller = AtlasFiles.mifareSeller(old5);
        int newSeller = AtlasFiles.mifareSeller(new5);
        if (oldSeller != newSeller) {
            result.warnings.add("FixedArea seller changes from " + oldSeller
                    + " to " + newSeller);
        }
        int oldBitTest = AtlasFiles.mifareBitTest(old5);
        int newBitTest = AtlasFiles.mifareBitTest(new5);
        if (oldBitTest != newBitTest) {
            result.warnings.add("FixedArea BitTest changes from " + oldBitTest
                    + " to " + newBitTest);
        }
    }

    private static void addUnknownRangeWarning(Result result, byte[][] existing,
                                               byte[][] planned, int page,
                                               int from, int to, String label) {
        byte[] oldPage = page(existing, page);
        byte[] newPage = page(planned, page);
        if (oldPage.length < to + 1 || newPage.length < to + 1) return;
        byte[] oldRange = Arrays.copyOfRange(oldPage, from, to + 1);
        byte[] newRange = Arrays.copyOfRange(newPage, from, to + 1);
        if (allZero(oldRange) || Arrays.equals(oldRange, newRange)) return;
        result.warnings.add(label + " would be overwritten (0x"
                + AtlasCatalog.hex(oldRange) + " -> 0x"
                + AtlasCatalog.hex(newRange) + ")");
    }

    private static boolean differs(byte[][] existing, byte[][] planned, int from, int to) {
        for (int i = from; i <= to; i++) {
            if (!Arrays.equals(page(existing, i), page(planned, i))) return true;
        }
        return false;
    }

    private static int countTripRecords(byte[][] pages) {
        int count = 0;
        for (int start : new int[]{8, 12}) {
            if (!allZero(page(pages, start)) || !allZero(page(pages, start + 1))) count++;
        }
        return count;
    }

    private static int legacyProductCode(byte[] page5) {
        if (page5 == null || page5.length < 2) return -1;
        return ((page5[0] & 0xFF) << 8) | (page5[1] & 0xFF);
    }

    private static boolean isSubscription(byte[] page3) {
        return page3 != null && page3.length >= 4
                && (page3[0] & 0xFF) == 0x80
                && page3[1] == 0 && page3[2] == 0 && page3[3] == 0;
    }

    private static boolean allZero(byte[] data) {
        if (data == null) return true;
        for (byte b : data) if (b != 0) return false;
        return true;
    }

    private static int length(byte[][] pages) {
        return pages == null ? 0 : pages.length;
    }

    /** Null-safe, zero-padded 4-byte page. */
    private static byte[] page(byte[][] pages, int index) {
        if (pages == null || index < 0 || index >= pages.length
                || pages[index] == null) {
            return new byte[4];
        }
        if (pages[index].length == 4) return pages[index];
        return Arrays.copyOf(pages[index], 4);
    }

    private static String join(List<Integer> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(values.get(i));
        }
        return sb.toString();
    }

    private static String colonHex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format(Locale.US, "%02X", data[i] & 0xFF));
        }
        return sb.toString();
    }
}
