package ang3l.opus.decoder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java decoders for the OPUS / Calypso transit (event) records.
 *
 * <p>Two layouts are implemented:
 *
 * <ul>
 *   <li>{@link #decodeOpus(byte[])} — the layout recovered from the OPUS
 *       {@code 0x2010} event file and from Metrodroid's EN1545 Opus profile.
 *       This is the layout used by {@link Trip}.</li>
 *   <li>{@link #decodeEvent(byte[])} — the generic EN1545 Intercode event
 *       layout (28-bit {@code GenBmp} + optional fields), useful for cards
 *       that store the full event model (and for decoder regression tests).</li>
 * </ul>
 *
 * <p>No Android imports: the class is used by the JVM tests.
 */
public final class AtlasTrip {

    private AtlasTrip() {
    }

    // ------------------------------------------------------------------
    // OPUS 0x2010 event record
    // ------------------------------------------------------------------

    /** Decoded OPUS event/trip record. */
    public static final class Opus implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public final byte[] raw;
        public final boolean empty;
        public boolean truncated;
        public final String error;

        public final int dateDays;
        public final int timeMinutes;
        /** 19 bits between the timestamp and the Opus bitmap ("UnknownX"). */
        public final int unknownX;
        /** 9-bit Opus bitmap: B, provider, C, route, contract pointer, nested. */
        public final int bitmap;

        public Integer unknownA;
        public Integer unknownB;
        public Integer serviceProvider;
        public Integer unknownC;
        public Integer routeNumber;
        public Integer unknownD;
        public Integer unknownE;
        public Integer contractPointer;

        public int nestedBitmap;
        public Integer firstStampDays;
        public Integer firstStampMinutes;
        public Integer simulation;
        public Integer unknownF;
        public Integer unknownG;
        public Integer unknownH;
        public Integer unknownI;

        public final List<String> notes = new ArrayList<>();

        private Opus(byte[] raw, boolean empty, boolean truncated, String error,
                     int dateDays, int timeMinutes, int unknownX, int bitmap) {
            this.raw = raw;
            this.empty = empty;
            this.truncated = truncated;
            this.error = error;
            this.dateDays = dateDays;
            this.timeMinutes = timeMinutes;
            this.unknownX = unknownX;
            this.bitmap = bitmap;
            this.unknownA = null;
            this.unknownB = null;
            this.serviceProvider = null;
            this.unknownC = null;
            this.routeNumber = null;
            this.unknownD = null;
            this.unknownE = null;
            this.contractPointer = null;
            this.nestedBitmap = 0;
            this.firstStampDays = null;
            this.firstStampMinutes = null;
            this.simulation = null;
            this.unknownF = null;
            this.unknownG = null;
            this.unknownH = null;
            this.unknownI = null;
        }

        /**
         * Map the raw EN1545 service-provider code to the legacy operator id
         * used by {@code res/xml/operators.xml} (RTC=20, STM=8, ...).
         *
         * <p>The old reader took 8 bits at instant 63, which is effectively
         * {@code serviceProvider << 2 | topTwoBits(unknownC)}.  The known
         * OPUS providers are mapped explicitly; an unknown provider keeps the
         * derived {@code << 2} value so the UI still has a stable number.
         */
        public int legacyOperatorId() {
            if (serviceProvider == null) return 0;
            switch (serviceProvider) {
                case 2: return 8;   // STM
                case 3: return 12;  // RTL
                case 4: return 16;  // RTM
                case 5: return 20;  // RTC
                case 6: return 24;  // STL
                case 16: return 64; // STLévis
                default: return serviceProvider << 2;
            }
        }

        /** Event-code candidate (Opus "UnknownB"); null when absent. */
        public Integer eventCodeCandidate() {
            return unknownB;
        }

        /**
         * Transfer candidate.  The Opus layout does not label this byte, so
         * the EN1545 event-code convention (low nibble 6/7) is only applied
         * when the byte is present.  Unknown/absent data returns false.
         */
        public boolean isTransferCandidate() {
            if (unknownB == null) return false;
            int code = unknownB & 0x0F;
            return code == 6 || code == 7;
        }

        /** Validation/result candidate; null when the layout has no field. */
        public Integer validationResultCandidate() {
            return unknownA;
        }

        /** Fare candidate; the Opus layout does not carry EventPriceAmount. */
        public Integer fareAmountCandidate() {
            return null;
        }

        public int routeNumberValue() {
            return routeNumber == null ? 0 : routeNumber;
        }

        public String rawHex() {
            return AtlasCatalog.hex(raw);
        }
    }

    /**
     * Decode an OPUS {@code 0x2010} event record.
     *
     * <p>Layout (Metrodroid {@code OpusTransaction} / EN1545 Opus profile):
     * <pre>
     *   EventDateStamp             14
     *   EventTimeStamp             11
     *   UnknownX                   19
     *   bitmap                      9  (presence, LSB first)
     *     [0] UnknownA              8
     *     [1] UnknownB              8
     *     [2] EventServiceProvider  8
     *     [3] UnknownC             16
     *     [4] EventRouteNumber     16
     *     [5] UnknownD             16
     *     [6] UnknownE             16
     *     [7] EventContractPointer  5
     *     [8] nested bitmap         7
     *           FirstStampDate     14
     *           FirstStampTime     11
     *           Simulation          1
     *           UnknownF            4
     *           UnknownG            4
     *           UnknownH            4
     *           UnknownI            4
     * </pre>
     */
    public static Opus decodeOpus(byte[] data) {
        byte[] raw = data == null ? new byte[0] : data;

        if (raw.length < 2) {
            return new Opus(raw, true, false, "record is only " + raw.length + " bytes", 0, 0, 0, 0);
        }
        if ((raw[0] & 0xFF) == 0 && (raw[1] & 0xFF) == 0) {
            return new Opus(raw, true, false, null, 0, 0, 0, 0);
        }

        AtlasBits bits = new AtlasBits(raw);
        int date = bits.read(14);
        int time = bits.read(11);
        int unknownX = bits.read(19);
        int bitmap = bits.read(9);
        if (date < 0 || time < 0 || unknownX < 0 || bitmap < 0) {
            Opus t = new Opus(raw, false, true, "truncated before the Opus bitmap", 0, 0, 0, 0);
            t.notes.add("record is " + raw.length + " bytes; header needs 7");
            return t;
        }

        Opus out2 = new Opus(raw, false, false, null, date, time, unknownX, bitmap);
        if (unknownX != 0) {
            out2.notes.add(String.format(Locale.US,
                    "UnknownX (19 bits) = 0x%05X; kept raw", unknownX));
        }

        int[] sizes = {8, 8, 8, 16, 16, 16, 16, 5, 7};
        String[] names = {"UnknownA", "UnknownB", "EventServiceProvider", "UnknownC",
                "EventRouteNumber", "UnknownD", "UnknownE", "EventContractPointer",
                "nested"};
        Integer[] values = new Integer[sizes.length];

        for (int i = 0; i < sizes.length; i++) {
            if ((bitmap & (1 << i)) == 0) continue;
            if (i == 8) {
                int nested = bits.read(7);
                if (nested < 0) {
                    out2.truncated = true;
                    out2.notes.add("truncated in nested opus bitmap");
                    break;
                }
                out2.nestedBitmap = nested;
                int[] nsizes = {14, 11, 1, 4, 4, 4, 4};
                Integer[] nvalues = new Integer[nsizes.length];
                for (int j = 0; j < nsizes.length; j++) {
                    if ((nested & (1 << j)) == 0) continue;
                    int v = bits.read(nsizes[j]);
                    if (v < 0) {
                        out2.truncated = true;
                        out2.notes.add("truncated in nested opus fields");
                        break;
                    }
                    nvalues[j] = v;
                }
                out2.firstStampDays = nvalues[0];
                out2.firstStampMinutes = nvalues[1];
                out2.simulation = nvalues[2];
                out2.unknownF = nvalues[3];
                out2.unknownG = nvalues[4];
                out2.unknownH = nvalues[5];
                out2.unknownI = nvalues[6];
            } else {
                int v = bits.read(sizes[i]);
                if (v < 0) {
                    out2.truncated = true;
                    out2.notes.add("truncated in " + names[i]);
                    break;
                }
                values[i] = v;
            }
        }

        out2.unknownA = values[0];
        out2.unknownB = values[1];
        out2.serviceProvider = values[2];
        out2.unknownC = values[3];
        out2.routeNumber = values[4];
        out2.unknownD = values[5];
        out2.unknownE = values[6];
        out2.contractPointer = values[7];

        if (out2.truncated) {
            out2.notes.add("raw record kept: " + AtlasCatalog.hex(raw));
        }
        return out2;
    }

    // ------------------------------------------------------------------
    // Generic EN1545 Intercode event record
    // ------------------------------------------------------------------

    /** Decoded generic EN1545 event (full 28-bit GenBmp model). */
    public static final class Event {
        public final byte[] raw;
        public final int dateDays;
        public final int timeMinutes;
        public final int genBitmap;
        public final Map<String, Integer> fields = new LinkedHashMap<>();
        public boolean truncated;
        public final String error;
        public final List<String> notes = new ArrayList<>();

        private Event(byte[] raw, int dateDays, int timeMinutes, int genBitmap,
                      boolean truncated, String error) {
            this.raw = raw;
            this.dateDays = dateDays;
            this.timeMinutes = timeMinutes;
            this.genBitmap = genBitmap;
            this.truncated = truncated;
            this.error = error;
        }

        public Integer get(String name) {
            return fields.get(name);
        }

        public Integer eventCode() { return fields.get("EventCode"); }
        public Integer eventResult() { return fields.get("EventResult"); }
        public Integer serviceProvider() { return fields.get("EventServiceProvider"); }
        public Integer routeNumber() { return fields.get("EventRouteNumber"); }
        public Integer priceAmount() { return fields.get("EventPriceAmount"); }
        public Integer contractPointer() { return fields.get("EventContractPointer"); }
        public Integer vehicleId() { return fields.get("EventVehicleId"); }
        public Integer locationId() { return fields.get("EventLocationId"); }

        public boolean transfer() {
            Integer code = eventCode();
            if (code == null) return false;
            int nibble = code & 0x0F;
            return nibble == 6 || nibble == 7;
        }

        public boolean rejected() {
            Integer result = eventResult();
            return result != null && result != 0;
        }

        /** First stamp parsed from the nested EventDataBmp, when present. */
        public Integer firstStampDays() { return fields.get("EventDataDateFirstStamp"); }
        public Integer firstStampMinutes() { return fields.get("EventDataTimeFirstStamp"); }
    }

    /** Field order after the 28-bit GenBmp, from the recovered event model. */
    private static final String[] EVENT_NAMES = {
            "EventDisplayData", "EventNetworkId", "EventCode", "EventResult",
            "EventServiceProvider", "EventNotokCounter", "EventSerialNumber",
            "EventDestination", "EventLocationId", "EventLocationGate",
            "EventDevice", "EventRouteNumber", "EventRouteVariant",
            "EventRouteJourneyRun", "EventVehicleId", "EventVehicleClass",
            "EventLocationType", "EventEmployee", "EventLocationReference",
            "EventJourneyInterchanges", "EventPeriodJourneys",
            "EventTotalJourneys", "EventJourneyDistance", "EventPriceAmount",
            "EventPriceUnit", "EventContractPointer", "EventAuthenticator",
            "EventDataBmp"
    };
    private static final int[] EVENT_SIZES = {
            8, 24, 8, 8, 8, 8, 24, 16, 16, 8, 16, 16, 8, 16, 16, 8, 5,
            240, 16, 8, 16, 16, 16, 16, 16, 5, 16, 5
    };
    private static final String[] EVENT_DATA_NAMES = {
            "EventDataDateFirstStamp", "EventDataTimeFirstStamp",
            "EventDataSimulation", "EventDataTrip", "EventDataRouteDirection"
    };
    private static final int[] EVENT_DATA_SIZES = {14, 11, 1, 2, 2};

    /**
     * Decode the generic EN1545 Intercode event record (date, time,
     * 28-bit GenBmp, conditional fields).  Presence bits are consumed from
     * the least significant bit of GenBmp, matching the recovered decoder
     * engine.
     */
    public static Event decodeEvent(byte[] data) {
        byte[] raw = data == null ? new byte[0] : data;
        if (raw.length < 2) {
            return new Event(raw, 0, 0, 0, true, "record is only " + raw.length + " bytes");
        }
        AtlasBits bits = new AtlasBits(raw);
        int date = bits.read(14);
        int time = bits.read(11);
        int gen = bits.read(28);
        if (date < 0 || time < 0 || gen < 0) {
            return new Event(raw, 0, 0, 0, true, "truncated before GenBmp");
        }
        Event out = new Event(raw, date, time, gen, false, null);

        for (int i = 0; i < EVENT_NAMES.length; i++) {
            if ((gen & (1 << i)) == 0) continue;
            int size = EVENT_SIZES[i];
            int value = bits.read(size);
            if (value < 0) {
                out.truncated = true;
                out.notes.add("truncated in " + EVENT_NAMES[i]);
                break;
            }
            if (i == 27) {
                // EventDataBmp is itself a bitmap for the five nested fields.
                out.fields.put(EVENT_NAMES[i], value);
                for (int j = 0; j < EVENT_DATA_NAMES.length; j++) {
                    if ((value & (1 << j)) == 0) continue;
                    int nv = bits.read(EVENT_DATA_SIZES[j]);
                    if (nv < 0) {
                        out.truncated = true;
                        out.notes.add("truncated in " + EVENT_DATA_NAMES[j]);
                        break;
                    }
                    out.fields.put(EVENT_DATA_NAMES[j], nv);
                }
            } else {
                out.fields.put(EVENT_NAMES[i], value);
            }
        }
        if (out.truncated) {
            out.notes.add("raw record kept: " + AtlasCatalog.hex(raw));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    static String fieldHex(Integer value, int bits) {
        if (value == null) return null;
        int digits = (bits + 3) / 4;
        return String.format(Locale.US, "%0" + digits + "X", value);
    }
}
