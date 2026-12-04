package ang3l.opus.decoder;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Plain-JVM tests for the G20 FCI-driven enumeration model.
 *
 * <p>Fixtures are synthetic SELECT responses built from the recovered
 * ISO/Calypso FCI layouts (docs/atlas/06-atr-fci.md) plus the existing OPUS
 * records already used by {@link AtlasFilesTest}.
 */
public class AtlasEnumerationTest {

    private static final String OPUS01_ENV =
            "04789200091C3C2A83A33260A0E2C17C1B150000000000000000000000";
    private static final String OPUS01_CONTRACT =
            "1E0A0049BC62F27FF48DE32400000000000020000000000000000000";

    // 62 0E  80 02 003A  82 01 01  83 02 2001  8A 01 3D
    private static final String FCP_TRANSPARENT =
            "620E8002003A820101830220018A013D";
    // 62 27 80 02 0057 82 01 02 83 02 2020 8A 01 4D 85 17 <23 bytes>
    private static final String FCP_FIXED_RECORD =
            "622780020057820102830220208A014D8517"
                    + "4D04021D03011D041F1F1F1F1F0000202000000000000000";
    private static final String FCI_DF =
            "6F0D840BA000000291D12404009101";

    @Test
    public void transparentFcpDecodesTypeSfiAndSize() {
        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(FCP_TRANSPARENT));
        assertTrue(fcp.parsed);
        assertTrue(fcp.fcpTemplate);
        assertEquals(AtlasEnumeration.FileType.TRANSPARENT, fcp.type);
        assertEquals(0x2001, fcp.fid);
        assertEquals(0x3D, fcp.sfi);
        assertEquals(58, fcp.fileSize);
        assertEquals(-1, fcp.recordCount);
        assertEquals(-1, fcp.recordLength);
    }

    @Test
    public void calypsoProprietaryFcpGivesRecordCountAndLength() {
        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(FCP_FIXED_RECORD));
        assertTrue(fcp.parsed);
        assertEquals(AtlasEnumeration.FileType.FIXED_RECORD, fcp.type);
        assertEquals(0x2020, fcp.fid);
        assertEquals(0x4D, fcp.sfi);
        assertEquals(29, fcp.recordLength);
        assertEquals(3, fcp.recordCount);
        assertEquals(87, fcp.fileSize);
        assertTrue(fcp.hasRecordInfo());
    }

    @Test
    public void dfFciIsRecognisedFromTemplateAndDfName() {
        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(FCI_DF));
        assertTrue(fcp.parsed);
        assertTrue(fcp.fciTemplate);
        assertEquals(AtlasEnumeration.FileType.DF, fcp.type);
        assertTrue(fcp.isDf());
        assertEquals("A000000291D12404009101", AtlasCatalog.hex(fcp.aid));
    }

    @Test
    public void recordPlanReadsEveryRecordNotJustOne() {
        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(FCP_FIXED_RECORD));
        AtlasEnumeration.Plan plan = AtlasEnumeration.planReads(fcp, 16);
        assertEquals(3, plan.ops.size());
        for (int i = 0; i < plan.ops.size(); i++) {
            AtlasEnumeration.ReadOp op = plan.ops.get(i);
            assertEquals(AtlasEnumeration.ReadOp.Kind.RECORD, op.kind);
            assertEquals(i + 1, op.record);
            assertEquals(0x4D, op.sfi);
        }
        assertTrue(plan.note.contains("READ RECORD 1..3"));
    }

    @Test
    public void transparentPlanChunksBinaryReads() {
        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(FCP_TRANSPARENT));
        AtlasEnumeration.Plan plan = AtlasEnumeration.planReads(fcp, 16);
        assertEquals(1, plan.ops.size());
        AtlasEnumeration.ReadOp op = plan.ops.get(0);
        assertEquals(AtlasEnumeration.ReadOp.Kind.BINARY, op.kind);
        assertEquals(0, op.offset);
        assertEquals(58, op.length);
        assertEquals(58, plan.expectedBytes);
    }

    @Test
    public void unknownRecordCountIsBounded() {
        // Descriptor says fixed record, but only a size is present.
        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(
                "620E8002003A8201028302202A8A0145"));
        AtlasEnumeration.Plan plan = AtlasEnumeration.planReads(fcp, 4);
        assertEquals(4, plan.ops.size());
        assertTrue(plan.note.contains("count not in FCI"));
    }

    @Test
    public void dfPlanHasNoReads() {
        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(FCI_DF));
        AtlasEnumeration.Plan plan = AtlasEnumeration.planReads(fcp, 16);
        assertTrue(plan.isEmpty());
        assertTrue(plan.note.contains("DF"));
    }

    @Test
    public void knownTicketEfDescriptor08IsReadAsRecord() {
        String fci = "85170A04081D011F1010100002030200000000000000FFFFFF9000";
        AtlasEnumeration.Fcp raw = AtlasEnumeration.parseFci(hex(fci));
        assertEquals(AtlasEnumeration.FileType.DF, raw.type);
        assertTrue(AtlasEnumeration.planReads(raw, 4).isEmpty());

        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(fci), 0x202A);
        assertEquals(AtlasEnumeration.FileType.FIXED_RECORD, fcp.type);
        assertEquals(0x0A, fcp.sfi);
        assertEquals(29, fcp.recordLength);
        assertEquals(1, fcp.recordCount);
        AtlasEnumeration.Plan plan = AtlasEnumeration.planReads(fcp, 4);
        assertEquals(1, plan.ops.size());
        assertEquals(AtlasEnumeration.ReadOp.Kind.RECORD, plan.ops.get(0).kind);
        assertEquals(1, plan.ops.get(0).record);
        assertEquals(0x0A, plan.ops.get(0).sfi);
    }

    @Test
    public void knownTicketFidSetIsExact() {
        for (int fid = 0x202A; fid <= 0x202F; fid++) {
            assertTrue(AtlasEnumeration.isKnownTicketFid(fid));
        }
        assertFalse(AtlasEnumeration.isKnownTicketFid(0x2029));
        assertFalse(AtlasEnumeration.isKnownTicketFid(0x2030));
        assertFalse(AtlasEnumeration.isKnownTicketFid(0x2069));
    }

    @Test
    public void realDfIsNotOverriddenByTicketFid() {
        AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(hex(FCI_DF), 0x3F02);
        assertEquals(AtlasEnumeration.FileType.DF, fcp.type);
        assertTrue(AtlasEnumeration.planReads(fcp, 4).isEmpty());
    }

    @Test
    public void deepScanKnownRecordsDecode() {
        String icc = "00000000000000000000000000000000C1F42F9B296720000800710034";
        assertTrue(AtlasEnumeration.decodeKnown(0x0002, 0x02,
                Arrays.asList(hex(icc))).contains("C1F42F9B"));

        assertTrue(AtlasEnumeration.decodeKnown(0x3F04, 0x04,
                Arrays.asList(hex("334D54522E4943410000000000000000")))
                .contains("3MTR.ICA"));
        assertTrue(AtlasEnumeration.decodeKnown(0x2004, 0x04,
                Arrays.asList(hex("315449432E4943410000000000000000")))
                .contains("1TIC.ICA"));

        String bcl = "4F04008B80F80802578BC0C001E07E0200948400000000000000000000";
        assertTrue(AtlasEnumeration.decodeKnown(0x2030, 0x06,
                Arrays.asList(hex(bcl))).contains("BestContractList"));
    }

    @Test
    public void structuredFileJsonIncludesRecords() {
        AtlasEnumeration.FileReport r =
                new AtlasEnumeration.FileReport(0x202A, 0x0A, "FID");
        r.type = AtlasEnumeration.FileType.FIXED_RECORD;
        r.status = AtlasEnumeration.Status.FOUND;
        r.statusWord = 0x9000;
        r.role = "ticket EF 1";
        r.addRecord(1, hex("0000010000000000000000FFFFFF000000000000000000000000000000"), 0x9000);
        String json = AtlasEnumeration.filesJson(Arrays.asList(r));
        assertTrue(json.contains("\"fid\":8234"));
        assertTrue(json.contains("\"sfi\":10"));
        assertTrue(json.contains("\"record\":1"));
        assertTrue(json.contains("000001"));
    }

    @Test
    public void offlinePlanForKnownFiles() {
        // FCI strings captured by the 12-card deep scan (SW 9000 stripped).
        AtlasEnumeration.Fcp icc = AtlasEnumeration.parseFci(hex(
                "85170204021D011F00000000000000000000000000000000009000"), 0x0002);
        assertEquals(AtlasEnumeration.FileType.FIXED_RECORD, icc.type);
        assertEquals(29, icc.recordLength);
        assertEquals(1, icc.recordCount);
        assertEquals(1, AtlasEnumeration.planReads(icc, 4).ops.size());

        AtlasEnumeration.Fcp env = AtlasEnumeration.parseFci(hex(
                "85170704021D011F10000000010000000000000000000000009000"), 0x2001);
        assertEquals(AtlasEnumeration.FileType.FIXED_RECORD, env.type);
        assertEquals(29, env.recordLength);
        assertEquals(1, AtlasEnumeration.planReads(env, 4).ops.size());

        AtlasEnumeration.Fcp trips = AtlasEnumeration.parseFci(hex(
                "85170804041D031F10101000030303000000000000000000009000"), 0x2010);
        assertEquals(AtlasEnumeration.FileType.VARIABLE_RECORD, trips.type);
        assertEquals(29, trips.recordLength);
        assertEquals(3, trips.recordCount);
        assertEquals(3, AtlasEnumeration.planReads(trips, 4).ops.size());

        AtlasEnumeration.Fcp contracts = AtlasEnumeration.parseFci(hex(
                "85170904021D041F10100000020300000000000000000000009000"), 0x2020);
        assertEquals(AtlasEnumeration.FileType.FIXED_RECORD, contracts.type);
        assertEquals(4, contracts.recordCount);
        assertEquals(4, AtlasEnumeration.planReads(contracts, 4).ops.size());

        AtlasEnumeration.Fcp security = AtlasEnumeration.parseFci(hex(
                "851704040210011F10000000010000000000000000000000009000"), 0x3F04);
        assertEquals(16, security.recordLength);
        assertEquals(1, security.recordCount);
    }

    @Test
    public void fallbackPlanProbesBinaryThenRecords() {
        AtlasEnumeration.Plan plan = AtlasEnumeration.planFallbackProbe(3);
        assertEquals(4, plan.ops.size());
        assertEquals(AtlasEnumeration.ReadOp.Kind.BINARY, plan.ops.get(0).kind);
        assertEquals(1, plan.ops.get(1).record);
        assertEquals(3, plan.ops.get(3).record);
    }

    @Test
    public void statusWordsAreClassifiedInsteadOfCollapsed() {
        assertEquals(AtlasEnumeration.Status.FOUND,
                AtlasEnumeration.statusFromSw(0x9000));
        assertEquals(AtlasEnumeration.Status.NOT_FOUND,
                AtlasEnumeration.statusFromSw(0x6A82));
        assertEquals(AtlasEnumeration.Status.CONDITIONS,
                AtlasEnumeration.statusFromSw(0x6985));
        assertEquals(AtlasEnumeration.Status.RECORD_NOT_FOUND,
                AtlasEnumeration.statusFromSw(0x6A83));
        assertEquals(AtlasEnumeration.Status.WRONG_PARAMETERS,
                AtlasEnumeration.statusFromSw(0x6A86));
        assertEquals(AtlasEnumeration.Status.NOT_SUPPORTED,
                AtlasEnumeration.statusFromSw(0x6D00));
        assertEquals(AtlasEnumeration.Status.INVALIDATED,
                AtlasEnumeration.statusFromSw(0x6283));
        assertEquals(AtlasEnumeration.Status.TIMEOUT,
                AtlasEnumeration.statusFromIo(false, "Transceive timed out"));
        assertEquals(AtlasEnumeration.Status.TAG_LOST,
                AtlasEnumeration.statusFromIo(true, "tag lost"));
        assertEquals(AtlasEnumeration.Status.IO_ERROR,
                AtlasEnumeration.statusFromIo(false, "boom"));
    }

    @Test
    public void fileReportKeepsReasonForNotCapturedFiles() {
        AtlasEnumeration.FileReport missing = new AtlasEnumeration.FileReport(
                0x1234, -1, "FID");
        missing.status = AtlasEnumeration.Status.NOT_FOUND;
        missing.statusWord = 0x6A82;
        assertTrue(missing.notCapturedReason().contains("6A82"));
        assertTrue(missing.line().contains("not found"));

        AtlasEnumeration.FileReport conditions = new AtlasEnumeration.FileReport(
                0x2001, 0x3D, "FID");
        conditions.status = AtlasEnumeration.Status.CONDITIONS;
        conditions.statusWord = 0x6985;
        assertTrue(conditions.notCapturedReason().contains("6985"));
    }

    @Test
    public void summaryDistinguishesStatusClasses() {
        List<AtlasEnumeration.FileReport> reports = new ArrayList<>();
        AtlasEnumeration.FileReport found = new AtlasEnumeration.FileReport(
                0x2001, 0x3D, "FID");
        found.status = AtlasEnumeration.Status.FOUND;
        found.addRecord(1, hex(OPUS01_ENV), 0x9000);
        reports.add(found);
        AtlasEnumeration.FileReport missing = new AtlasEnumeration.FileReport(
                0x2002, -1, "FID");
        missing.status = AtlasEnumeration.Status.NOT_FOUND;
        reports.add(missing);
        AtlasEnumeration.FileReport cond = new AtlasEnumeration.FileReport(
                0x2003, -1, "FID");
        cond.status = AtlasEnumeration.Status.CONDITIONS;
        reports.add(cond);
        String summary = AtlasEnumeration.summary(reports, 3, false, null);
        assertTrue(summary.contains("probes=3"));
        assertTrue(summary.contains("notFound=1"));
        assertTrue(summary.contains("conditions=1"));
        assertTrue(summary.contains("records=1"));
    }

    @Test
    public void decodeRouterFeedsEnvironmentBclCountersAndContracts() {
        List<byte[]> env = new ArrayList<>();
        env.add(hex(OPUS01_ENV));
        String envSummary = AtlasEnumeration.decodeKnown(0x2001, 0x3D, env);
        assertTrue(envSummary.startsWith("Environment"));
        assertTrue(envSummary.contains("network=1196033"));

        List<byte[]> counters = new ArrayList<>();
        counters.add(hex("000001000002000003000004"));
        assertEquals("Counters: 1/2/3/4",
                AtlasEnumeration.decodeKnown(-1, 0x19, counters));

        List<byte[]> contracts = new ArrayList<>();
        contracts.add(hex(OPUS01_CONTRACT));
        String contractSummary = AtlasEnumeration.decodeKnown(0x2020, 0x4D, contracts);
        assertTrue(contractSummary.startsWith("contract1"));
        assertTrue(contractSummary.contains("tariff=0024"));
    }

    @Test
    public void directoryParserExtractsC1Fids() {
        // C0 0A  C1 02 20 01  C1 02 20 10  C1 02 00 03
        List<Integer> fids = AtlasEnumeration.parseDirectoryFids(
                hex("C00CC1022001C1022010C1020003"));
        assertEquals(3, fids.size());
        assertEquals(Integer.valueOf(0x2001), fids.get(0));
        assertEquals(Integer.valueOf(0x2010), fids.get(1));
        assertEquals(Integer.valueOf(0x0003), fids.get(2));
    }

    @Test
    public void roleForUsesCatalogAndReadRule() {
        assertTrue(AtlasEnumeration.roleFor(0x2001, 0x3D).contains("contract / environment"));
        assertTrue(AtlasEnumeration.roleFor(-1, 0x1E).contains("BestContractList"));
        assertTrue(AtlasEnumeration.roleFor(0xDEAD, -1).contains("unknown"));
    }

    @Test
    public void emptyAndTruncatedFciDoNotThrow() {
        AtlasEnumeration.Fcp empty = AtlasEnumeration.parseFci(new byte[0]);
        assertFalse(empty.parsed);
        assertEquals(AtlasEnumeration.FileType.UNKNOWN, empty.type);
        assertNull(empty.aid);

        AtlasEnumeration.Fcp truncated = AtlasEnumeration.parseFci(hex("620B8002003A"));
        assertTrue(truncated.parsed);
        assertTrue(truncated.notes.toString().contains("runs past")
                || truncated.notes.toString().contains("unknown FCI tag"));
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
