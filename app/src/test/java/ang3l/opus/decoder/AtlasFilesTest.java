package ang3l.opus.decoder;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Plain-JVM tests for the G10/G12/G13 decoders.
 *
 * <p>Fixtures are the existing OPUS/MIFARE captures plus synthetic records
 * built from the recovered HID/Spirtech schemas (see FILES_FCI_IDENTITY.md).
 */
public class AtlasFilesTest {

    // opus-01.xml: Environment / EF 0x2001 record (9000 removed).
    private static final String OPUS01_ENV =
            "04789200091C3C2A83A33260A0E2C17C1B150000000000000000000000";
    // opus-01.xml: contract record 0 (9000 removed).
    private static final String OPUS01_CONTRACT =
            "1E0A0049BC62F27FF48DE32400000000000020000000000000000000";
    // fixture-mifare-01 pages 5-7 (FixedArea), synthetic certificate.
    private static final String MIFARE01_FIXED =
            "30DF452300000000A1B2C3D4";

    @Test
    public void environmentDecodesHolderAndValidity() {
        AtlasFiles.Environment env = AtlasFiles.decodeEnvironment(hex(OPUS01_ENV));
        assertFalse(env.empty);
        assertFalse(env.truncated);
        assertEquals(Integer.valueOf(1), env.version);
        assertEquals(Integer.valueOf(0xF), env.generalBitmap);
        assertEquals(Long.valueOf(1196033L), env.networkId);
        assertEquals("1196033", env.networkIdBcd());
        assertEquals(Integer.valueOf(35), env.applicationIssuerId);
        assertEquals(Integer.valueOf(8673), env.validityEndDays);
        assertEquals(Integer.valueOf(5), env.dataBitmap);
        assertEquals(Integer.valueOf(0), env.cardStatus);
        assertEquals(Integer.valueOf(0x83), env.cardLogo);
        assertEquals(Integer.valueOf(1), env.cardUtilisation);
        assertEquals(Integer.valueOf(0x46), env.holderGeneralBitmap);
        assertEquals(Integer.valueOf(1), env.holderBirthBitmap);
        assertEquals(Long.valueOf(0x93050716L), env.holderBirthDateRaw);
        assertEquals(4, env.holderProfiles.size());
        assertEquals(Integer.valueOf(0x5), env.holderProfiles.get(0).bitmap);
        assertEquals(Integer.valueOf(60), env.holderProfiles.get(0).number);
        assertEquals(Integer.valueOf(1733), env.holderProfiles.get(0).dateDays);
        assertTrue(env.notes.isEmpty());
    }

    @Test
    public void environmentShortRecordIsTruncatedNotThrown() {
        AtlasFiles.Environment env = AtlasFiles.decodeEnvironment(hex("047892"));
        assertTrue(env.truncated);
        assertEquals(Integer.valueOf(1), env.version);
        assertNotNull(env.notes);
    }

    @Test
    public void contractFullFieldsAreConditional() {
        AtlasFiles.ContractData cd = AtlasFiles.decodeContractData(hex(OPUS01_CONTRACT), 61);
        assertEquals(Integer.valueOf(0x1FD), cd.dataBitmap);
        assertEquals(Integer.valueOf(35), cd.saleAgent);      // bit 0
        assertNull(cd.saleSecureDevice);                      // bit 1 absent
        assertEquals(Integer.valueOf(7730), cd.saleDateDays); // bit 2
        assertEquals(Integer.valueOf(512), cd.saleTimeMinutes);
        assertEquals(Integer.valueOf(0), cd.reloadDateDays);
        assertEquals(Integer.valueOf(0), cd.validityLimitDays);
        assertEquals(Integer.valueOf(0), cd.endInhibitionDays);
        assertEquals(Integer.valueOf(0), cd.inhibition);
        assertEquals(Integer.valueOf(1), cd.used);
        assertFalse(cd.truncated);
    }

    @Test
    public void atlasContractExposesFullFieldsWithoutChangingLegacy() {
        AtlasContract.Fields f = AtlasContract.decode(hex(OPUS01_CONTRACT), null);
        assertEquals(Integer.valueOf(0x1FD), f.contractDataBitmap);
        assertEquals(Integer.valueOf(0x23), f.counterBits); // legacy = SaleAgent
        assertEquals(Integer.valueOf(7730), f.saleDateDays);
        assertEquals(Integer.valueOf(512), f.saleTimeMinutes);
        assertEquals(Integer.valueOf(1), f.status);
        assertEquals(Integer.valueOf(35), f.saleAgent);
        assertNull(f.saleSecureDevice);
        assertEquals(Integer.valueOf(1), f.used);
    }

    @Test
    public void bestContractListIsPresenceGated() {
        BitWriter w = new BitWriter();
        w.write(1, 4);          // BestContractSize
        w.write(0xF, 4);        // BCBitmap1: provider/type/priority/pointer
        w.write(5, 8);          // TariffProvider1
        w.write(0x0024, 16);    // TariffType1
        w.write(2, 4);          // TariffPriority1
        w.write(3, 5);          // ContractPointer1
        AtlasFiles.BestContractList bcl = AtlasFiles.decodeBestContractList(w.toBytes(19));
        assertEquals(Integer.valueOf(1), bcl.size);
        assertEquals(1, bcl.contracts.size());
        AtlasFiles.BestContract c = bcl.contracts.get(0);
        assertEquals(Integer.valueOf(5), c.tariffProvider);
        assertEquals(Integer.valueOf(0x24), c.tariffType);
        assertEquals(Integer.valueOf(2), c.tariffPriority);
        assertEquals(Integer.valueOf(3), c.contractPointer);
        assertFalse(bcl.truncated);
    }

    @Test
    public void bestContractListTruncationKeepsRaw() {
        AtlasFiles.BestContractList bcl = AtlasFiles.decodeBestContractList(hex("1F"));
        assertTrue(bcl.truncated);
        assertEquals(0, bcl.contracts.size());
        assertTrue(bcl.notes.size() > 0);
    }

    @Test
    public void eventLogUsesRecoveredNamesAndSizes() {
        BitWriter w = new BitWriter();
        w.write(7739, 14);       // EventDateStamp
        w.write(1279, 11);       // EventTimeStamp
        int gen = (1 << 0) | (1 << 1) | (1 << 2) | (1 << 4)
                | (1 << 7) | (1 << 8);
        w.write(gen, 28);        // EventGeneralBitmap
        w.write(0x16, 8);        // EventCode
        w.write(0x00, 8);        // EventResult
        w.write(5, 8);           // EventServiceProvider
        w.write(317, 16);        // EventRouteNumber
        w.write(1, 5);           // EventContractPointer
        int nested = (1 << 0) | (1 << 1) | (1 << 4) | (1 << 5) | (1 << 6);
        w.write(nested, 7);      // EventDataBitmap
        w.write(7739, 14);       // DateFirstStamp
        w.write(1279, 11);       // TimeFirstStamp
        w.write(120, 8);         // InterchangesCounter
        w.write(2, 4);           // FirstStampPassengerCounter
        w.write(3, 4);           // InterchangesPassengerCounter
        AtlasFiles.EventLog ev = AtlasFiles.decodeEventLog(w.toBytes(29));
        assertFalse(ev.truncated);
        assertEquals(Integer.valueOf(7739), ev.dateDays);
        assertEquals(Integer.valueOf(1279), ev.timeMinutes);
        assertEquals(Integer.valueOf(0x16), ev.get("EventCode"));
        assertEquals(Integer.valueOf(0), ev.get("EventResult"));
        assertEquals(Integer.valueOf(5), ev.get("EventServiceProvider"));
        assertEquals(Integer.valueOf(317), ev.get("EventRouteNumber"));
        assertEquals(Integer.valueOf(1), ev.get("EventContractPointer"));
        assertEquals(Integer.valueOf(120), ev.get("EventData_InterchangesCounter"));
        assertEquals(Integer.valueOf(2), ev.get("EventData_FirstStampPassengerCounter"));
        assertEquals(Integer.valueOf(3), ev.get("EventData_InterchangesPassengerCounter"));
    }

    @Test
    public void countersSplitIntoFour24BitValues() {
        byte[] raw = hex("000001000002000003000004");
        List<AtlasFiles.Counter> counters = AtlasFiles.decodeCounters(raw);
        assertEquals(4, counters.size());
        assertEquals(Long.valueOf(1), counters.get(0).value);
        assertEquals(Long.valueOf(2), counters.get(1).value);
        assertEquals(Long.valueOf(3), counters.get(2).value);
        assertEquals(Long.valueOf(4), counters.get(3).value);
        assertTrue(AtlasFiles.decodeCounter(hex("010203")).value == 0x010203L);
    }

    @Test
    public void idFileDecodesAgentFields() {
        BitWriter w = new BitWriter();
        w.write(0x12345, 20);
        w.write(7, 8);
        w.write(1, 1);
        w.write(0, 1);
        w.write(8000, 14);
        w.write(8001, 14);
        AtlasFiles.Record id = AtlasFiles.decodeIdFile(w.toBytes(10));
        assertEquals(Integer.valueOf(0x12345), id.get("AgentID"));
        assertEquals(Integer.valueOf(7), id.get("AgentCompany"));
        assertEquals(Integer.valueOf(1), id.get("OperatingModeAuthorized"));
        assertEquals(Integer.valueOf(0), id.get("MaintenanceModeAuthorized"));
        assertEquals(Integer.valueOf(8000), id.get("OperatingModeValidityEndDate"));
        assertEquals(Integer.valueOf(8001), id.get("MaintenanceModeValidityEndDate"));
    }

    @Test
    public void mifareFixedAreaDecodesAllFields() {
        AtlasFiles.FixedArea fa = AtlasFiles.decodeFixedArea(hex(MIFARE01_FIXED), 0x30DF);
        assertFalse(fa.truncated);
        assertEquals(9, fa.fields.size());
        assertEquals(3, fa.get("NumeroMasqueCodage").value);
        assertEquals(0x30DF, fa.get("NumeroProduit").value);
        assertEquals(5, fa.get("ReseauTransportProduit").value);
        assertEquals(0, fa.get("BitTest").value);
        assertEquals(35, fa.get("NumeroExploitantVendeur").value);
        assertEquals(0, fa.get("DDVContract").value);
        assertEquals(0, fa.get("DLUContract").value);
        assertEquals(0xA1B2C3D4L, fa.get("Certificat").value);
    }

    @Test
    public void mifareVariableAreaExposesTwoTripSlots() {
        byte[][] pages = new byte[16][4];
        for (int i = 0; i < 16; i++) {
            pages[i] = new byte[]{(byte) i, (byte) i, (byte) i, (byte) i};
        }
        AtlasFiles.VariableArea va = AtlasFiles.decodeVariableArea(pages);
        assertFalse(va.truncated);
        assertEquals(2, va.slots.size());
        assertEquals("trip slot 1 (pages 8-11)", va.slots.get(0).name);
        assertEquals(32, va.raw.length);
        assertEquals("08080808" + "09090909" + "0A0A0A0A" + "0B0B0B0B",
                va.slots.get(0).rawHex());
    }

    // ------------------------------------------------------------------
    // G12 — FCI / ATR / ATS
    // ------------------------------------------------------------------

    @Test
    public void atsDecodesT0AndOptionalBytes() {
        byte[] ats = hex("067577810280");
        List<String> lines = AtlasCatalog.decodeAts(ats);
        String joined = join(lines);
        assertTrue(joined.contains("ATS TL=6"));
        assertTrue(joined.contains("ATS T0=75"));
        assertTrue(joined.contains("ATS TB="));
        assertTrue(joined.contains("ATS TC="));
        assertTrue(joined.contains("historical"));
    }

    @Test
    public void atsLengthMismatchIsLabelled() {
        String joined = join(AtlasCatalog.decodeAts(hex("0D7500")));
        assertTrue(joined.contains("length mismatch"));
    }

    @Test
    public void fciParsesAidAndNamesAndUnknownTag() {
        byte[] fci = hex("6F19840BA000000291D12404009101A50A" +
                "8002003A820128C90111");
        String joined = join(AtlasCatalog.parseTlv(fci));
        assertTrue(joined.contains("FCI template"));
        assertTrue(joined.contains("DF name / AID"));
        assertTrue(joined.contains("OPUS Transit AID"));
        assertTrue(joined.contains("file size"));
        assertTrue(joined.contains("C9 UNKNOWN TAG"));
    }

    @Test
    public void fciTruncationIsExplicit() {
        String joined = join(AtlasCatalog.parseTlv(hex("620B8002003A")));
        assertTrue(joined.contains("TRUNCATED"));
    }

    @Test
    public void calypsoProprietaryFciIsInterpreted() {
        byte[] fci = hex("8517" + "3D04" + "2801" + "3A01" + "000000000000"
                + "000000" + "2001" + "00000000" + "0000");
        String joined = join(AtlasCatalog.parseTlv(fci));
        assertTrue(joined.contains("Calypso proprietary FCI"));
        assertTrue(joined.contains("SFI"));
        assertTrue(joined.contains("file descriptor"));
    }

    @Test
    public void atrT1FingerprintAndTck() {
        // 3B 9B 11 81 01 + 11 historical bytes; TCK = XOR of T0..last historical.
        byte[] atr = hex("3B9B118101534F4D41544C4153323030");
        int tck = 0;
        for (int i = 1; i < atr.length; i++) tck ^= atr[i] & 0xFF;
        byte[] withTck = new byte[atr.length + 1];
        System.arraycopy(atr, 0, withTck, 0, atr.length);
        withTck[atr.length] = (byte) tck;
        String joined = join(AtlasCatalog.decodeAtr(withTck));
        assertTrue(joined.contains("TS=3B"));
        assertTrue(joined.contains("T0=9B"));
        assertTrue(joined.contains("SOMATLAS200"));
        assertTrue(joined.contains("SOMA Atlas 200"));
        assertTrue(joined.contains("TCK/check"));
        assertTrue(joined.contains("OK"));
    }

    @Test
    public void fciAidExtractionWorks() {
        byte[] fci = hex("6F0D840BA000000291D12404009101");
        assertEquals("A000000291D12404009101",
                AtlasCatalog.hex(AtlasCatalog.extractAid(fci)));
    }

    @Test
    public void identityHelpersNameUidAndTechnology() {
        String uid = join(AtlasCatalog.describeUid(hex("04A01011223344")));
        assertTrue(uid.contains("7 bytes"));
        assertTrue(uid.contains("04:A0:10:11:22:33:44"));
        String tech = AtlasCatalog.describeTechnology(
                "android.nfc.tech.IsoDep, android.nfc.tech.NfcA",
                hex("534F4D41544C4153323030"), null);
        assertTrue(tech.contains("ISO-DEP"));
        assertTrue(tech.contains("SOMA Atlas 200"));
        assertEquals("OPUS Transit AID (cdm.readrule)",
                AtlasCatalog.aidName(hex("A000000291D12404009101")));
        assertNull(AtlasCatalog.aidName(hex("A0000000031010")));
    }

    @Test
    public void readRuleRolesAreRecoveredOrExplicitlyUnknown() {
        assertEquals("Environment / Holder", AtlasCatalog.readRuleRole(0x07));
        assertEquals("BestContractList", AtlasCatalog.readRuleRole(0x1E));
        assertTrue(AtlasCatalog.readRuleRole(0x11).contains("not published"));
        assertTrue(AtlasCatalog.readRuleDetail().contains("SFI 07"));
        assertTrue(AtlasCatalog.readRuleDetail().contains("SFI 11"));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static String join(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) sb.append(line).append('\n');
        return sb.toString();
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static final class BitWriter {
        private final StringBuilder bits = new StringBuilder();

        void write(int value, int count) {
            for (int i = count - 1; i >= 0; i--) {
                bits.append(((value >> i) & 1) != 0 ? '1' : '0');
            }
        }

        byte[] toBytes(int byteCount) {
            while (bits.length() < byteCount * 8) bits.append('0');
            byte[] out = new byte[byteCount];
            for (int i = 0; i < byteCount; i++) {
                String b = bits.substring(i * 8, i * 8 + 8);
                out[i] = (byte) Integer.parseInt(b, 2);
            }
            return out;
        }
    }
}
