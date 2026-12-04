package ang3l.opus.decoder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java decoder for the OPUS contract / subscription record and the
 * matching ticket-slot record.
 *
 * <p>The contract layout is the one recovered from the OPUS card and used by
 * Metrodroid's {@code OpusSubscription} / EN1545 model:
 *
 * <pre>
 *   ContractUnknownA        3
 *   ContractBitmap          4  (bit 0 provider, 1 tariff, 2 validity, 3 details)
 *   ContractProvider        8
 *   ContractTariff         16
 *   ContractValidityBmp     2  (bit 0 start, 1 end)
 *   ContractStartDate      14
 *   ContractEndDate        14
 *   ContractUnknownB       17  (top 9 = ContractDataBitmap, low 8 = counter bits)
 *   ContractSaleDate       14
 *   ContractSaleTime       11
 *   ContractUnknownC       36
 *   ContractStatus          8
 *   ContractUnknownD       36
 * </pre>
 *
 * <p>Fields that are not part of this recovered layout (zones, transfer
 * permissions, per-ticket validity semantics) are deliberately left as raw
 * bits/hex instead of being guessed.  See {@code DECODER_COMPLETENESS.md}.
 */
public final class AtlasContract {

    private AtlasContract() {
    }

    /** Decoded OPUS contract + ticket-slot record. */
    public static final class Fields implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public final byte[] contractRaw;
        public final byte[] ticketRaw;

        public final boolean empty;
        public boolean truncated;
        public final String error;

        public final int unknownA;
        public final int contractBitmap;
        public Integer provider;
        public Integer tariff;

        public Integer validityBitmap;
        public Integer startDays;
        public Integer endDays;

        public boolean detailsPresent;
        public Integer contractDataBitmap;
        public Integer counterBits;
        public Integer saleDateDays;
        public Integer saleTimeMinutes;
        public String unknownCHex;
        public Integer status;
        public String unknownDHex;

        // Full conditional ContractData fields from the recovered Spirtech
        // schema (AtlasFiles.decodeContractData).  These are additive: the
        // legacy fields above keep their previous meaning/values.
        public Integer saleAgent;
        public Long saleSecureDevice;
        public Integer reloadDateDays;
        public Integer validityLimitDays;
        public Integer endInhibitionDays;
        public Integer inhibition;
        public Integer used;

        // Ticket-slot record.  The exact meaning of the bitmaps is not
        // published; keep them as raw values and expose the legacy count.
        public int ticketCount;
        public int ticketCountLittleEndian16;
        public String ticketSlotHex;
        public String ticketValidityHex;
        public String ticketTailHex;
        public boolean ticketTruncated;

        public final List<String> notes = new ArrayList<>();

        private Fields(byte[] contractRaw, byte[] ticketRaw, boolean empty,
                       int unknownA, int contractBitmap) {
            this.contractRaw = contractRaw;
            this.ticketRaw = ticketRaw;
            this.empty = empty;
            this.error = null;
            this.unknownA = unknownA;
            this.contractBitmap = contractBitmap;
            this.ticketSlotHex = "";
            this.ticketValidityHex = "";
            this.ticketTailHex = "";
        }

        public boolean hasProvider() { return provider != null; }
        public boolean hasTariff() { return tariff != null; }
        public boolean hasValidity() { return validityBitmap != null; }
        public boolean hasDetails() { return detailsPresent; }

        public String contractBitmapHex() {
            return String.format(Locale.US, "%X", contractBitmap);
        }

        public String validityBitmapHex() {
            return validityBitmap == null ? null
                    : String.format(Locale.US, "%X", validityBitmap);
        }

        public String contractDataBitmapHex() {
            if (contractDataBitmap == null) return null;
            return String.format(Locale.US, "%03X", contractDataBitmap);
        }

        public String statusName() {
            if (status == null) return null;
            switch (status) {
                case 0x00: return "unused / not yet started";
                case 0x01: return "started / active";
                case 0xFF: return "expired";
                default: return String.format(Locale.US, "unknown (0x%02X)", status);
            }
        }

        public String ticketSlotSummary() {
            StringBuilder sb = new StringBuilder();
            sb.append("count=").append(ticketCount)
                    .append(" le16=").append(ticketCountLittleEndian16);
            if (ticketSlotHex != null && !ticketSlotHex.isEmpty()) {
                sb.append(" slots=").append(ticketSlotHex);
            }
            if (ticketValidityHex != null && !ticketValidityHex.isEmpty()) {
                sb.append(" validity=").append(ticketValidityHex);
            }
            return sb.toString();
        }
    }

    /** Decode a contract record and its ticket-slot record. */
    public static Fields decode(byte[] contract, byte[] ticket) {
        byte[] c = contract == null ? new byte[0] : contract;
        byte[] t = ticket == null ? new byte[0] : ticket;

        AtlasBits bits = new AtlasBits(c);
        int unknownA = bits.read(3);
        int bitmap = bits.read(4);
        if (unknownA < 0 || bitmap < 0) {
            Fields f = new Fields(c, t, true, 0, 0);
            f.truncated = true;
            f.notes.add("contract record is only " + c.length + " bytes");
            decodeTicket(f, t);
            return f;
        }

        Fields f = new Fields(c, t, false, unknownA, bitmap);

        if ((bitmap & 0x01) != 0) {
            int v = bits.read(8);
            if (v < 0) {
                f.truncated = true;
                f.notes.add("truncated in ContractProvider");
            } else {
                f.provider = v;
            }
        }
        if ((bitmap & 0x02) != 0) {
            int v = bits.read(16);
            if (v < 0) {
                f.truncated = true;
                f.notes.add("truncated in ContractTariff");
            } else {
                f.tariff = v;
            }
        }

        if ((bitmap & 0x04) != 0) {
            int vbm = bits.read(2);
            if (vbm < 0) {
                f.truncated = true;
                f.notes.add("truncated in validity bitmap");
            } else {
                f.validityBitmap = vbm;
                if ((vbm & 0x01) != 0) f.startDays = bits.read(14);
                if ((vbm & 0x02) != 0) f.endDays = bits.read(14);
                if (f.startDays != null && f.startDays < 0) f.startDays = null;
                if (f.endDays != null && f.endDays < 0) f.endDays = null;
            }
        }

        if ((bitmap & 0x08) != 0) {
            f.detailsPresent = true;
            AtlasFiles.ContractData full = AtlasFiles.decodeContractData(c, bits.position());
            if (full.dataBitmap != null) {
                f.contractDataBitmap = full.dataBitmap;
            }
            f.saleAgent = full.saleAgent;
            f.saleSecureDevice = full.saleSecureDevice;
            f.reloadDateDays = full.reloadDateDays;
            f.validityLimitDays = full.validityLimitDays;
            f.endInhibitionDays = full.endInhibitionDays;
            f.inhibition = full.inhibition;
            f.used = full.used;
            if (full.truncated) {
                f.truncated = true;
                f.notes.add("truncated in conditional contract data fields");
            }
            int unknownB = bits.read(17);
            if (unknownB < 0) {
                f.truncated = true;
                f.notes.add("truncated in contract details (UnknownB)");
            } else {
                // The first 9 bits are the documented ContractDataBitmap;
                // the remaining 8 bits are kept as counter/unknown bits.
                f.contractDataBitmap = (unknownB >> 8) & 0x1FF;
                f.counterBits = unknownB & 0xFF;

                int saleDate = bits.read(14);
                int saleTime = bits.read(11);
                long unknownC = bits.readLong(36);
                int status = bits.read(8);
                long unknownD = bits.readLong(36);
                if (saleDate < 0 || saleTime < 0 || unknownC < 0
                        || status < 0 || unknownD < 0) {
                    f.truncated = true;
                    f.notes.add("truncated in contract details (sale/status)");
                } else {
                    f.saleDateDays = saleDate;
                    f.saleTimeMinutes = saleTime;
                    f.unknownCHex = fixedHex(unknownC, 36);
                    f.status = status;
                    f.unknownDHex = fixedHex(unknownD, 36);
                }
            }
        }

        if (f.truncated) {
            f.notes.add("contract raw kept: " + AtlasCatalog.hex(c));
        }
        decodeTicket(f, t);
        return f;
    }

    private static void decodeTicket(Fields f, byte[] t) {
        if (t.length == 0) {
            f.notes.add("no ticket record supplied");
            return;
        }
        // Legacy count: byte 2 (bit 16, 8 bits) — matches the old reader.
        f.ticketCount = t.length > 2 ? (t[2] & 0xFF) : 0;
        // The same two bytes interpreted as a little-endian 16-bit count.
        f.ticketCountLittleEndian16 = t.length > 2 ? (t[2] & 0xFF) : 0;
        if (t.length > 3) f.ticketCountLittleEndian16 |= (t[3] & 0xFF) << 8;

        f.ticketSlotHex = AtlasCatalog.hex(slice(t, 0, Math.min(4, t.length)));
        if (t.length >= 14) {
            f.ticketValidityHex = AtlasCatalog.hex(slice(t, 11, 14));
            f.ticketTailHex = AtlasCatalog.hex(slice(t, 14, t.length));
        } else {
            f.ticketValidityHex = AtlasCatalog.hex(slice(t, 11, t.length));
            f.ticketTailHex = "";
            f.ticketTruncated = true;
            f.notes.add("ticket record is only " + t.length + " bytes; "
                    + "validity bitmap needs at least 14");
        }
        if (f.ticketCount == 0 && f.ticketCountLittleEndian16 == 0
                && !isAllZero(f.ticketSlotHex)) {
            f.notes.add("ticket count is 0 but slot bitmap is not zero; "
                    + "count semantics may differ for this product");
        }
    }

    private static boolean isAllZero(String hex) {
        if (hex == null) return true;
        for (int i = 0; i < hex.length(); i++) {
            if (hex.charAt(i) != '0') return false;
        }
        return true;
    }

    private static String fixedHex(long value, int bits) {
        int digits = (bits + 3) / 4;
        return String.format(Locale.US, "%0" + digits + "X", value);
    }

    private static byte[] slice(byte[] data, int from, int to) {
        int end = Math.min(to, data.length);
        if (from >= end) return new byte[0];
        byte[] out = new byte[end - from];
        System.arraycopy(data, from, out, 0, out.length);
        return out;
    }
}
