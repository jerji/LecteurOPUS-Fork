package ang3l.opus.decoder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java decoders for the remaining recovered OPUS / Calypso files.
 *
 * <p>The layouts come from the HID/Spirtech card models recovered from
 * {@code libs-release-1.jar} ({@code xp.f$j}, {@code xp.f$c}, {@code xp.f$l},
 * {@code xp.f$a}, {@code xp.f$g}, {@code xp.f$n}) and the physical read rule
 * in {@code cdm.readrule} (SFI 07/08/1E/09/19/1D/11).  They are plain Java so
 * they can be exercised by the host JVM tests.
 *
 * <p>Nothing here invents a field: when the record is shorter than the
 * recovered schema, or when a bitmap says a conditional field is absent, the
 * raw bytes are kept and the record is flagged {@code truncated} / the field
 * stays {@code null}.  See {@code FILES_FCI_IDENTITY.md}.
 */
public final class AtlasFiles {

    private AtlasFiles() {
    }

    // ------------------------------------------------------------------
    // Generic helpers
    // ------------------------------------------------------------------

    /** One field of a recovered schema: name, bit length, is-bitmap, format. */
    public static final class Spec {
        public final String name;
        public final int bits;
        public final boolean bitmap;
        public final String format;

        Spec(String name, int bits, boolean bitmap, String format) {
            this.name = name;
            this.bits = bits;
            this.bitmap = bitmap;
            this.format = format;
        }
    }

    private static Spec s(String name, int bits, String format) {
        return new Spec(name, bits, false, format);
    }

    private static Spec bmp(String name, int bits, String format) {
        return new Spec(name, bits, true, format);
    }

    /**
     * Decode a fixed list of fields.  Stops at the first field that does not
     * fit and returns the values decoded so far plus a truncation flag.
     */
    public static final class Record {
        public final byte[] raw;
        public final Map<String, Integer> values = new LinkedHashMap<>();
        public final List<String> notes = new ArrayList<>();
        public boolean truncated;
        public final String error;

        Record(byte[] raw, boolean truncated, String error) {
            this.raw = raw;
            this.truncated = truncated;
            this.error = error;
        }

        public Integer get(String name) {
            return values.get(name);
        }

        public String hex() {
            return AtlasCatalog.hex(raw);
        }
    }

    public static Record decodeFields(byte[] data, Spec[] specs) {
        byte[] raw = data == null ? new byte[0] : data;
        AtlasBits bits = new AtlasBits(raw);
        if (raw.length == 0) {
            Record r = new Record(raw, true, "empty record");
            r.notes.add("record is empty");
            return r;
        }
        Record out = new Record(raw, false, null);
        for (Spec spec : specs) {
            if (spec.bits >= 32) {
                long lv = bits.readLong(spec.bits);
                if (lv < 0) {
                    out.truncated = true;
                    out.notes.add("truncated in " + spec.name + " (needs " + spec.bits + " bits)");
                    break;
                }
                out.values.put(spec.name, (int) lv);
            } else {
                int value = bits.read(spec.bits);
                if (value < 0) {
                    out.truncated = true;
                    out.notes.add("truncated in " + spec.name + " (needs " + spec.bits + " bits)");
                    break;
                }
                out.values.put(spec.name, value);
            }
        }
        if (out.truncated) {
            out.notes.add("raw kept: " + AtlasCatalog.hex(raw));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Environment + Holder (SFI 07, virtual EF 0x2001)
    // ------------------------------------------------------------------

    private static final Spec[] ENVIRONMENT_SPECS = {
            s("EnvVersionNumber", 6, "Decimal"),
            bmp("EnvGeneralBitmapINVALIDATED", 7, "Hexadecimal"),
            s("EnvNetworkId", 24, "BCD"),
            s("EnvApplicationIssuerId", 8, "Decimal"),
            s("EnvApplicationValidityEndDate", 14, "Date"),
            bmp("EnvDataBitmap", 4, "Hexadecimal"),
            s("EnvDataCardStatus", 1, "Boolean"),
            s("EnvData_CardLogo", 8, "Hexadecimal"),
            s("EnvData_CardUtilisation", 1, "Boolean"),
            s("dummy0", 0, "Hexadecimal"),
            bmp("HolderGeneralBitmap", 8, "Hexadecimal"),
            bmp("HolderBirthBitmap", 2, "Hexadecimal"),
            s("HolderBirthDate", 32, "DateF"),
            s("dummy1", 0, "Hexadecimal"),
            bmp("HolderProfiles", 4, "Decimal"),
    };

    private static final Spec[] HOLDER_PROFILE_SPECS = {
            bmp("HolderProfileBitmap", 3, "Hexadecimal"),
            s("HolderProfileNumber", 6, "Decimal"),
            s("HolderProfileDate", 14, "Date"),
            s("dummy", 0, "Hexadecimal"),
    };

    /** Decoded Environment/Holder file. */
    public static final class Environment {
        public final Record record;
        public final byte[] raw;
        public final boolean empty;
        public boolean truncated;
        public final String error;
        public final Integer version;
        public final Integer generalBitmap;
        public final Long networkId;
        public final Integer applicationIssuerId;
        public final Integer validityEndDays;
        public final Integer dataBitmap;
        public final Integer cardStatus;
        public final Integer cardLogo;
        public final Integer cardUtilisation;
        public final Integer holderGeneralBitmap;
        public final Integer holderBirthBitmap;
        public final Long holderBirthDateRaw;
        public final Integer holderProfilesCount;
        public final List<HolderProfile> holderProfiles = new ArrayList<>();
        public final List<String> notes = new ArrayList<>();

        private Environment(Record record) {
            this.record = record;
            this.raw = record.raw;
            this.empty = record.raw.length == 0;
            this.truncated = record.truncated;
            this.error = record.error;
            this.version = record.get("EnvVersionNumber");
            this.generalBitmap = record.get("EnvGeneralBitmapINVALIDATED");
            Integer net = record.get("EnvNetworkId");
            this.networkId = net == null ? null
                    : Long.valueOf(net.longValue() & 0xFFFFFFL);
            this.applicationIssuerId = record.get("EnvApplicationIssuerId");
            this.validityEndDays = record.get("EnvApplicationValidityEndDate");
            this.dataBitmap = record.get("EnvDataBitmap");
            this.cardStatus = record.get("EnvDataCardStatus");
            this.cardLogo = record.get("EnvData_CardLogo");
            this.cardUtilisation = record.get("EnvData_CardUtilisation");
            this.holderGeneralBitmap = record.get("HolderGeneralBitmap");
            this.holderBirthBitmap = record.get("HolderBirthBitmap");
            Integer birth = record.get("HolderBirthDate");
            this.holderBirthDateRaw = birth == null ? null
                    : Long.valueOf(birth.longValue() & 0xFFFFFFFFL);
            this.holderProfilesCount = record.get("HolderProfiles");
        }

        /** 24-bit network id rendered as its 6 BCD digits (e.g. 1196033 -> 1196033). */
        public String networkIdBcd() {
            if (networkId == null) return null;
            String digits = String.format(Locale.US, "%06d", networkId);
            return digits;
        }
    }

    /** One HolderProfiles entry (up to four in the recovered schema). */
    public static final class HolderProfile {
        public final Integer bitmap;
        public final Integer number;
        public final Integer dateDays;

        HolderProfile(Integer bitmap, Integer number, Integer dateDays) {
            this.bitmap = bitmap;
            this.number = number;
            this.dateDays = dateDays;
        }

        public boolean present() {
            return bitmap != null && bitmap != 0;
        }
    }

    public static Environment decodeEnvironment(byte[] data) {
        Record base = decodeFields(data, ENVIRONMENT_SPECS);
        Environment env = new Environment(base);
        env.notes.addAll(base.notes);

        byte[] raw = data == null ? new byte[0] : data;
        AtlasBits bits = new AtlasBits(raw);
        if (!bits.skip(6 + 7 + 24 + 8 + 14 + 4 + 1 + 8 + 1 + 0 + 8 + 2 + 32 + 0 + 4)) {
            // The header/prefix decoded above; the profile array is optional
            // only when the record is genuinely short.
            env.truncated = true;
            if (raw.length > 0 && !base.truncated) {
                env.notes.add("holder profile array is absent; record ends after "
                        + (bits.position() / 8) + " bytes");
            }
            return env;
        }
        for (int i = 0; i < 4; i++) {
            Integer bm = null, num = null, date = null;
            boolean complete = true;
            for (Spec spec : HOLDER_PROFILE_SPECS) {
                int v = bits.read(spec.bits);
                if (v < 0) {
                    complete = false;
                    break;
                }
                switch (spec.name) {
                    case "HolderProfileBitmap": bm = v; break;
                    case "HolderProfileNumber": num = v; break;
                    case "HolderProfileDate": date = v; break;
                    default: break;
                }
            }
            if (!complete) {
                env.truncated = true;
                env.notes.add("holder profile " + (i + 1) + " is truncated");
                break;
            }
            env.holderProfiles.add(new HolderProfile(bm, num, date));
        }
        return env;
    }

    // ------------------------------------------------------------------
    // BestContractList (SFI 1E)
    // ------------------------------------------------------------------

    /** One BestContractList entry. */
    public static final class BestContract {
        public final int index;
        public final Integer bitmap;
        public final Integer tariffProvider;
        public final Integer tariffType;
        public final Integer tariffPriority;
        public final Integer contractPointer;

        BestContract(int index, Integer bitmap, Integer tariffProvider,
                     Integer tariffType, Integer tariffPriority,
                     Integer contractPointer) {
            this.index = index;
            this.bitmap = bitmap;
            this.tariffProvider = tariffProvider;
            this.tariffType = tariffType;
            this.tariffPriority = tariffPriority;
            this.contractPointer = contractPointer;
        }

        public boolean present() {
            return bitmap != null && bitmap != 0;
        }
    }

    /** Decoded BestContractList. */
    public static final class BestContractList {
        public final byte[] raw;
        public final boolean empty;
        public boolean truncated;
        public final String error;
        public final Integer size;
        public final List<BestContract> contracts = new ArrayList<>();
        public final List<String> notes = new ArrayList<>();

        BestContractList(byte[] raw, Integer size, String error) {
            this.raw = raw;
            this.size = size;
            this.error = error;
            this.empty = raw.length == 0;
        }

        public String rawHex() {
            return AtlasCatalog.hex(raw);
        }
    }

    private static final Spec[] BCL_ENTRY_SPECS = {
            bmp("BCBitmap", 4, "Hexadecimal"),
            s("TariffProvider", 8, "Hexadecimal"),
            s("TariffType", 16, "Decimal"),
            s("TariffPriority", 4, "Decimal"),
            s("ContractPointer", 5, "Decimal"),
    };

    public static BestContractList decodeBestContractList(byte[] data) {
        byte[] raw = data == null ? new byte[0] : data;
        AtlasBits bits = new AtlasBits(raw);
        int size = bits.read(4);
        if (size < 0) {
            BestContractList bcl = new BestContractList(raw, null,
                    raw.length == 0 ? "empty record" : "truncated before BestContractSize");
            bcl.truncated = true;
            bcl.notes.add("BestContractSize needs 4 bits; record is "
                    + raw.length + " bytes");
            return bcl;
        }
        BestContractList out = new BestContractList(raw, size, null);
        int entries = Math.min(size, 4);
        if (size > 4) {
            out.notes.add("BestContractSize=" + size + " exceeds the four recovered "
                    + "schema entries; only 4 decoded");
        }
        for (int i = 0; i < entries; i++) {
            Integer bm = null, provider = null, type = null, priority = null, pointer = null;
            int b = bits.read(4);
            if (b < 0) {
                out.truncated = true;
                out.notes.add("truncated in BCBitmap" + (i + 1));
                break;
            }
            bm = b;
            if ((b & 0x01) != 0) {
                int v = bits.read(8);
                if (v < 0) { out.truncated = true; out.notes.add("truncated in TariffProvider" + (i + 1)); break; }
                provider = v;
            }
            if ((b & 0x02) != 0) {
                int v = bits.read(16);
                if (v < 0) { out.truncated = true; out.notes.add("truncated in TariffType" + (i + 1)); break; }
                type = v;
            }
            if ((b & 0x04) != 0) {
                int v = bits.read(4);
                if (v < 0) { out.truncated = true; out.notes.add("truncated in TariffPriority" + (i + 1)); break; }
                priority = v;
            }
            if ((b & 0x08) != 0) {
                int v = bits.read(5);
                if (v < 0) { out.truncated = true; out.notes.add("truncated in ContractPointer" + (i + 1)); break; }
                pointer = v;
            }
            out.contracts.add(new BestContract(i + 1, bm, provider, type, priority, pointer));
        }
        if (out.truncated) out.notes.add("raw kept: " + out.rawHex());
        return out;
    }

    // ------------------------------------------------------------------
    // Event log (SFI 09, virtual EF 0x2010)
    // ------------------------------------------------------------------

    private static final Spec[] EVENT_SPECS = {
            s("EventDateStamp", 14, "Date"),
            s("EventTimeStamp", 11, "Hour"),
            bmp("EventGeneralBitmap", 28, "Hexadecimal"),
    };

    /** Decoded EventLog / transit event with the recovered EN1545 names. */
    public static final class EventLog {
        public final byte[] raw;
        public final boolean empty;
        public boolean truncated;
        public final String error;
        public final Integer dateDays;
        public final Integer timeMinutes;
        public final Integer generalBitmap;
        public final Map<String, Integer> fields = new LinkedHashMap<>();
        public final List<String> notes = new ArrayList<>();

        EventLog(byte[] raw, Integer dateDays, Integer timeMinutes,
                 Integer generalBitmap, String error) {
            this.raw = raw;
            this.empty = raw.length == 0;
            this.dateDays = dateDays;
            this.timeMinutes = timeMinutes;
            this.generalBitmap = generalBitmap;
            this.error = error;
        }

        public Integer get(String name) {
            return fields.get(name);
        }

        public String rawHex() {
            return AtlasCatalog.hex(raw);
        }
    }

    /**
     * Decode the recovered EventLog layout.  The 28-bit EventGeneralBitmap is
     * a presence bitmap for the following fields, in the schema order.
     */
    public static EventLog decodeEventLog(byte[] data) {
        byte[] raw = data == null ? new byte[0] : data;
        if (raw.length < 2) {
            EventLog ev = new EventLog(raw, null, null, null,
                    raw.length == 0 ? "empty record" : "record is only " + raw.length + " bytes");
            ev.truncated = true;
            ev.notes.add("event header needs at least 7 bytes");
            return ev;
        }
        if ((raw[0] & 0xFF) == 0 && (raw[1] & 0xFF) == 0) {
            return new EventLog(raw, 0, 0, 0, null);
        }
        AtlasBits bits = new AtlasBits(raw);
        int date = bits.read(14);
        int time = bits.read(11);
        int gen = bits.read(28);
        if (date < 0 || time < 0 || gen < 0) {
            EventLog ev = new EventLog(raw, null, null, null, "truncated before EventGeneralBitmap");
            ev.truncated = true;
            return ev;
        }
        EventLog out = new EventLog(raw, date, time, gen, null);
        Spec[] fields = {
                s("EventCode", 8, "Decimal"),
                s("EventResult", 8, "Decimal"),
                s("EventServiceProvider", 8, "Decimal"),
                s("EventLocationID", 16, "Decimal"),
                s("EventRouteNumber", 16, "Decimal"),
                s("EventJourneyRun", 16, "Decimal"),
                s("EventVehicleId", 16, "Decimal"),
                s("EventContractPointer", 5, "Decimal"),
                bmp("EventDataBitmap", 7, "Hexadecimal"),
        };
        for (int i = 0; i < fields.length; i++) {
            if ((gen & (1 << i)) == 0) continue;
            int v = bits.read(fields[i].bits);
            if (v < 0) {
                out.truncated = true;
                out.notes.add("truncated in " + fields[i].name);
                break;
            }
            out.fields.put(fields[i].name, v);
        }
        if (!out.truncated && out.get("EventDataBitmap") != null) {
            int nested = out.get("EventDataBitmap");
            Spec[] dataSpecs = {
                    s("EventData_DateFirstStamp", 14, "Date"),
                    s("EventData_TimeFirstStamp", 11, "Hour"),
                    s("EventData_Simulation", 1, "Decimal"),
                    s("EventData_RouteDirection", 4, "Decimal"),
                    s("EventData_InterchangesCounter", 8, "Decimal"),
                    s("EventData_FirstStampPassengerCounter", 4, "Decimal"),
                    s("EventData_InterchangesPassengerCounter", 4, "Decimal"),
            };
            for (int i = 0; i < dataSpecs.length; i++) {
                if ((nested & (1 << i)) == 0) continue;
                int v = bits.read(dataSpecs[i].bits);
                if (v < 0) {
                    out.truncated = true;
                    out.notes.add("truncated in " + dataSpecs[i].name);
                    break;
                }
                out.fields.put(dataSpecs[i].name, v);
            }
        }
        if (out.truncated) out.notes.add("raw kept: " + out.rawHex());
        return out;
    }

    // ------------------------------------------------------------------
    // Counter files (SFI 19 = four 3-byte counters; SFI 0A-0D = 24-bit)
    // ------------------------------------------------------------------

    /** Decoded ContractDataValidityJourneys counter (24 bits). */
    public static final class Counter {
        public final byte[] raw;
        public final boolean truncated;
        public final Long value;

        Counter(byte[] raw, boolean truncated, Long value) {
            this.raw = raw;
            this.truncated = truncated;
            this.value = value;
        }

        public String rawHex() {
            return AtlasCatalog.hex(raw);
        }
    }

    public static Counter decodeCounter(byte[] data) {
        byte[] raw = data == null ? new byte[0] : data;
        if (raw.length < 3) {
            return new Counter(raw, true, null);
        }
        long v = ((raw[0] & 0xFFL) << 16) | ((raw[1] & 0xFFL) << 8) | (raw[2] & 0xFFL);
        return new Counter(raw, false, v);
    }

    /** Split the SFI 0x19 record into its four 3-byte counters. */
    public static List<Counter> decodeCounters(byte[] data) {
        List<Counter> out = new ArrayList<>();
        byte[] raw = data == null ? new byte[0] : data;
        for (int i = 0; i < 4; i++) {
            int from = i * 3;
            if (from >= raw.length) {
                out.add(new Counter(new byte[0], true, null));
                continue;
            }
            int to = Math.min(from + 3, raw.length);
            byte[] part = new byte[to - from];
            System.arraycopy(raw, from, part, 0, part.length);
            out.add(decodeCounter(part));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // ID file (AgentID / mode dates)
    // ------------------------------------------------------------------

    private static final Spec[] ID_FILE_SPECS = {
            s("AgentID", 20, "Hexadecimal"),
            s("AgentCompany", 8, "Decimal"),
            s("OperatingModeAuthorized", 1, "Boolean"),
            s("MaintenanceModeAuthorized", 1, "Boolean"),
            s("OperatingModeValidityEndDate", 14, "Date"),
            s("MaintenanceModeValidityEndDate", 14, "Date"),
    };

    public static Record decodeIdFile(byte[] data) {
        return decodeFields(data, ID_FILE_SPECS);
    }

    /**
     * Summary of the 29-byte ICC/ID record (the deep scan exposes the same
     * record as FID 0x0002).  Bytes 16-19 are the 32-bit card ID; the rest is
     * kept as raw tail because the full ICC layout is not recovered.
     */
    public static String decodeIccSummary(byte[] data) {
        if (data == null || data.length < 20) {
            return "ICC/ID: short record";
        }
        int cardId = Utils.bytesToInt(data, 128, 32) & 0xFFFFFFFF;
        StringBuilder sb = new StringBuilder("ICC/ID");
        sb.append(" cardId=").append(String.format(Locale.US, "%08X", cardId));
        if (data.length > 20) {
            int end = Math.min(data.length, 29);
            sb.append(" tail=").append(AtlasCatalog.hex(
                    Arrays.copyOfRange(data, 20, end)));
        }
        return sb.toString();
    }

    /**
     * Printable label carried by the 16-byte key/security EFs 0x3F04/0x2004
     * ("3MTR.ICA" / "1TIC.ICA").  Non-printable tails are dropped.
     */
    public static String decodeSecurityLabel(byte[] data) {
        if (data == null || data.length == 0) return "key/security: empty";
        StringBuilder sb = new StringBuilder();
        for (byte b : data) {
            int c = b & 0xFF;
            if (c == 0) break;
            if (c < 0x20 || c > 0x7E) {
                return "key/security: raw " + AtlasCatalog.hex(data);
            }
            sb.append((char) c);
        }
        return sb.length() == 0
                ? "key/security: empty"
                : "key/security label: " + sb;
    }

    // ------------------------------------------------------------------
    // Contract schema (full, conditional on ContractDataBitmap)
    // ------------------------------------------------------------------

    /** Full recovered contract data fields, conditionally present. */
    public static final class ContractData {
        public final Integer dataBitmap;
        public final Integer saleAgent;
        public final Long saleSecureDevice;
        public final Integer saleDateDays;
        public final Integer saleTimeMinutes;
        public final Integer reloadDateDays;
        public final Integer validityLimitDays;
        public final Integer endInhibitionDays;
        public final Integer inhibition;
        public final Integer used;
        public boolean truncated;

        ContractData(Integer dataBitmap, Integer saleAgent, Long saleSecureDevice,
                     Integer saleDateDays, Integer saleTimeMinutes,
                     Integer reloadDateDays, Integer validityLimitDays,
                     Integer endInhibitionDays, Integer inhibition, Integer used) {
            this.dataBitmap = dataBitmap;
            this.saleAgent = saleAgent;
            this.saleSecureDevice = saleSecureDevice;
            this.saleDateDays = saleDateDays;
            this.saleTimeMinutes = saleTimeMinutes;
            this.reloadDateDays = reloadDateDays;
            this.validityLimitDays = validityLimitDays;
            this.endInhibitionDays = endInhibitionDays;
            this.inhibition = inhibition;
            this.used = used;
        }
    }

    /**
     * Decode the contract data block from the bit position immediately after
     * the 14-bit validity end date.  The 9-bit ContractDataBitmap gates the
     * following fields in schema order.
     */
    public static ContractData decodeContractData(byte[] contract, int bitOffset) {
        byte[] raw = contract == null ? new byte[0] : contract;
        AtlasBits bits = new AtlasBits(raw);
        if (!bits.skip(bitOffset)) {
            ContractData cd = new ContractData(null, null, null, null, null,
                    null, null, null, null, null);
            cd.truncated = true;
            return cd;
        }
        int dataBitmap = bits.read(9);
        if (dataBitmap < 0) {
            ContractData cd = new ContractData(null, null, null, null, null,
                    null, null, null, null, null);
            cd.truncated = true;
            return cd;
        }
        Integer saleAgent = null;
        Long saleSecureDevice = null;
        Integer saleDate = null, saleTime = null, reload = null, limit = null, endInh = null;
        Integer inhibition = null, used = null;
        boolean truncated = false;
        if ((dataBitmap & 0x001) != 0) {
            int v = bits.read(8);
            if (v < 0) truncated = true; else saleAgent = v;
        }
        if (!truncated && (dataBitmap & 0x002) != 0) {
            long v = bits.readLong(32);
            if (v < 0) truncated = true; else saleSecureDevice = v;
        }
        if (!truncated && (dataBitmap & 0x004) != 0) {
            int v = bits.read(14);
            if (v < 0) truncated = true; else saleDate = v;
        }
        if (!truncated && (dataBitmap & 0x008) != 0) {
            int v = bits.read(11);
            if (v < 0) truncated = true; else saleTime = v;
        }
        if (!truncated && (dataBitmap & 0x010) != 0) {
            int v = bits.read(14);
            if (v < 0) truncated = true; else reload = v;
        }
        if (!truncated && (dataBitmap & 0x020) != 0) {
            int v = bits.read(14);
            if (v < 0) truncated = true; else limit = v;
        }
        if (!truncated && (dataBitmap & 0x040) != 0) {
            int v = bits.read(14);
            if (v < 0) truncated = true; else endInh = v;
        }
        if (!truncated && (dataBitmap & 0x080) != 0) {
            int v = bits.read(1);
            if (v < 0) truncated = true; else inhibition = v;
        }
        if (!truncated && (dataBitmap & 0x100) != 0) {
            int v = bits.read(1);
            if (v < 0) truncated = true; else used = v;
        }
        ContractData cd = new ContractData(dataBitmap, saleAgent, saleSecureDevice,
                saleDate, saleTime, reload, limit, endInh, inhibition, used);
        cd.truncated = truncated;
        return cd;
    }

    // ------------------------------------------------------------------
    // MIFARE FixedArea (pages 5-7) and VariableArea (pages 8-15)
    // ------------------------------------------------------------------

    /**
     * Spirtech CCM FixedArea fields from the recovered {@code alias_FixedPart}
     * (same layout as the old DataDump decoder).  The 96 bits are pages 5-7.
     */
    public static final class FixedArea {
        public final byte[] raw;
        public boolean truncated;
        public final List<Field> fields = new ArrayList<>();

        FixedArea(byte[] raw, boolean truncated) {
            this.raw = raw;
            this.truncated = truncated;
        }

        public Field get(String name) {
            for (Field f : fields) if (f.name.equals(name)) return f;
            return null;
        }
    }

    /** One decoded FixedArea field. */
    public static final class Field {
        public final String name;
        public final int bits;
        public final long value;
        public final String format;

        Field(String name, int bits, long value, String format) {
            this.name = name;
            this.bits = bits;
            this.value = value;
            this.format = format;
        }
    }

    private static final int[] FIXED_SIZES = {4, 14, 6, 1, 7, 14, 14, 4, 32};
    private static final String[] FIXED_NAMES = {
            "NumeroMasqueCodage", "NumeroProduit", "ReseauTransportProduit",
            "BitTest", "NumeroExploitantVendeur", "DDVContract",
            "DLUContract", "NonUtilise", "Certificat"
    };
    private static final String[] FIXED_FORMATS = {
            "hex", "decimal", "bitmap", "bool", "hex", "date", "date", "hex", "decimal"
    };

    /** Read a big-endian bit field, MSB first, from a byte array. */
    public static int readBits(byte[] data, int firstBit, int length) {
        byte[] raw = data == null ? new byte[0] : data;
        int value = 0;
        for (int i = 0; i < length; i++) {
            int bit = firstBit + i;
            int index = bit >> 3;
            if (index >= raw.length) return -1;
            value = (value << 1) | ((raw[index] >> (7 - (bit & 7))) & 1);
        }
        return value;
    }

    public static FixedArea decodeFixedArea(byte[] pages5to7, int productCodeOverride) {
        byte[] raw = pages5to7 == null ? new byte[0] : pages5to7;
        FixedArea out = new FixedArea(raw, raw.length < 12);
        int offset = 0;
        for (int i = 0; i < FIXED_NAMES.length; i++) {
            if (offset + FIXED_SIZES[i] > raw.length * 8) {
                out.truncated = true;
                break;
            }
            int val = readBits(raw, offset, FIXED_SIZES[i]);
            if (FIXED_NAMES[i].equals("NumeroProduit") && productCodeOverride != 0) {
                val = productCodeOverride;
            }
            long value = val & 0xFFFFFFFFL;
            out.fields.add(new Field(FIXED_NAMES[i], FIXED_SIZES[i], value, FIXED_FORMATS[i]));
            offset += FIXED_SIZES[i];
        }
        return out;
    }

    /**
     * Description of the MIFARE VariableArea (user pages after FixedArea).
     * The page ranges and the two trip slots are the ones recovered by G15;
     * bytes whose meaning is not published are kept raw.
     */
    public static final class VariableArea {
        public final byte[] raw;
        public final boolean truncated;
        public final List<Slot> slots = new ArrayList<>();

        VariableArea(byte[] raw, boolean truncated) {
            this.raw = raw;
            this.truncated = truncated;
        }
    }

    /** One page-aligned area inside VariableArea. */
    public static final class Slot {
        public final String name;
        public final int firstPage;
        public final byte[] raw;

        Slot(String name, int firstPage, byte[] raw) {
            this.name = name;
            this.firstPage = firstPage;
            this.raw = raw;
        }

        public String rawHex() {
            return AtlasCatalog.hex(raw);
        }
    }

    public static VariableArea decodeVariableArea(byte[][] pages) {
        byte[] raw = new byte[0];
        boolean truncated = pages == null || pages.length < 16;
        if (pages != null) {
            int count = Math.max(0, Math.min(pages.length, 16) - 8);
            raw = new byte[count * 4];
            for (int i = 0; i < count; i++) {
                byte[] p = pages[8 + i];
                if (p != null && p.length >= 4) {
                    System.arraycopy(p, 0, raw, i * 4, 4);
                } else {
                    truncated = true;
                }
            }
        }
        VariableArea out = new VariableArea(raw, truncated);
        addSlot(out, pages, "trip slot 1 (pages 8-11)", 8);
        addSlot(out, pages, "trip slot 2 (pages 12-15)", 12);
        return out;
    }

    private static void addSlot(VariableArea area, byte[][] pages, String name, int firstPage) {
        if (pages == null || pages.length < firstPage + 4) return;
        byte[] data = new byte[16];
        for (int i = 0; i < 4; i++) {
            byte[] p = pages[firstPage + i];
            if (p == null || p.length < 4) return;
            System.arraycopy(p, 0, data, i * 4, 4);
        }
        area.slots.add(new Slot(name, firstPage, data));
    }

    // ------------------------------------------------------------------
    // G15.14 / G15.17 / G15.18 — MIFARE page helpers
    // ------------------------------------------------------------------

    /**
     * The real 14-bit {@code NumeroProduit} from FA bits 4-17 (page 5).  The
     * app's legacy 16-bit product code is {@code (mask << 12) | (product >> 2)}
     * and loses the two low variant bits.
     */
    public static int mifareProductNumber14(byte[] page5) {
        return readBits(page5, 4, 14);
    }

    /** The 8-bit FixedArea value at FA bits 18-25 (page 5). */
    public static int mifareOperatorId(byte[] page5) {
        return readBits(page5, 18, 8);
    }

    /** Recovered 6/1/7 split of FA bits 18-31: network, BitTest, seller. */
    public static int mifareNetwork(byte[] page5) { return readBits(page5, 18, 6); }
    public static int mifareBitTest(byte[] page5) { return readBits(page5, 24, 1); }
    public static int mifareSeller(byte[] page5) { return readBits(page5, 25, 7); }

    /** FixedArea validity start (DDVContract) from page 6 bits 0-13. */
    public static int mifareDdvDays(byte[] page6) { return readBits(page6, 0, 14); }

    /** FixedArea validity end (DLUContract) from page 6 bits 14-27. */
    public static int mifareDluDays(byte[] page6) { return readBits(page6, 14, 14); }

    /**
     * Full NXP 7-byte UID from pages 0-1.  Returns {@code null} when the
     * identity pages are missing.  Pages 0-2 are redacted in the real corpus,
     * but the 19 fixture dumps retain them.
     */
    public static byte[] mifareUid(byte[][] pages) {
        if (pages == null || pages.length < 2
                || pages[0] == null || pages[0].length < 3
                || pages[1] == null || pages[1].length < 4) {
            return null;
        }
        return new byte[]{
                pages[0][0], pages[0][1], pages[0][2],
                pages[1][0], pages[1][1], pages[1][2], pages[1][3]};
    }

    /** {@code BCC0 = 0x88 ^ UID0 ^ UID1 ^ UID2} matches page 0 byte 3. */
    public static boolean mifareBcc0Valid(byte[][] pages) {
        if (pages == null || pages.length < 1
                || pages[0] == null || pages[0].length < 4) return false;
        int calc = 0x88 ^ (pages[0][0] & 0xFF) ^ (pages[0][1] & 0xFF)
                ^ (pages[0][2] & 0xFF);
        return calc == (pages[0][3] & 0xFF);
    }

    /** {@code BCC1 = UID3 ^ UID4 ^ UID5 ^ UID6} matches page 2 byte 0. */
    public static boolean mifareBcc1Valid(byte[][] pages) {
        if (pages == null || pages.length < 3
                || pages[1] == null || pages[1].length < 4
                || pages[2] == null || pages[2].length < 1) return false;
        int calc = (pages[1][0] & 0xFF) ^ (pages[1][1] & 0xFF)
                ^ (pages[1][2] & 0xFF) ^ (pages[1][3] & 0xFF);
        return calc == (pages[2][0] & 0xFF);
    }

    /**
     * NXP MF0ICU1 lock map from page 2: page 3 is lock0 bit 3, pages 4-7 are
     * lock0 bits 4-7, pages 8-15 are lock1 bits 0-7.  Pages 0-2 are always
     * write-protected.  This replaces the old {@code 3 + 2*b} loop, which the
     * 19 fixtures refute.
     */
    public static boolean[] mifareLockedPages(byte[] page2) {
        boolean[] locked = new boolean[16];
        locked[0] = true;
        locked[1] = true;
        locked[2] = true;
        if (page2 == null || page2.length < 3) return locked;
        int lock0 = page2[2] & 0xFF;
        int lock1 = page2.length > 3 ? page2[3] & 0xFF : 0;
        if ((lock0 & 0x08) != 0) locked[3] = true;
        for (int bit = 0; bit < 4; bit++) {
            if ((lock0 & (0x10 << bit)) != 0) locked[4 + bit] = true;
        }
        for (int bit = 0; bit < 8; bit++) {
            if ((lock1 & (1 << bit)) != 0) locked[8 + bit] = true;
        }
        return locked;
    }

    /**
     * G15.10 gate: GET_VERSION byte 2 is the product family.  {@code 0x03}
     * is the MIFARE Ultralight/EV1 family (page 3 = OTP ticket bitmap);
     * {@code 0x04} is NTAG (page 3 = Capability Container).  No version (the
     * classic, no-GET_VERSION path) keeps the ticket-bitmap decode.
     */
    public static boolean mifarePage3IsTicketBitmap(byte[] version) {
        if (version == null || version.length < 3) return true;
        return (version[2] & 0x0F) != 0x04;
    }

    /** Human-readable family for GET_VERSION byte 2, or {@code null}. */
    public static String mifareTagFamily(byte[] version) {
        if (version == null || version.length < 3) return null;
        int family = version[2] & 0x0F;
        if (family == 0x03) return "MIFARE Ultralight/EV1";
        if (family == 0x04) return "NTAG";
        return String.format(Locale.US, "NXP family 0x%02X", family);
    }
}
