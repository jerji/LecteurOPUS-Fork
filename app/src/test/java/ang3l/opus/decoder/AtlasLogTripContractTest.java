package ang3l.opus.decoder;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Plain-JVM fixtures for the G8/G9/G11 decoders.
 *
 * <p>Records are copied from the OPUS card fixtures under
 * {@code app/src/androidTest/assets/cards/opus-*.xml} (trailing 9000 status
 * word removed) and from the layouts in {@code docs/atlas/04-stored-value.md}
 * and the recovered EN1545 event model.
 */
public class AtlasLogTripContractTest {

    // opus-01.xml, transit record 0 (status word removed).
    private static final String OPUS01_TRIP0 =
            "78EE7F80000CF000284C4809E847BC773FCA0000000000000000000000";
    // opus-01.xml, transit record 2.
    private static final String OPUS01_TRIP2 =
            "78E9E680000CF00028311002F847BC74F34A0000000000000000000000";
    // opus-01.xml, contract record 0 + ticket record 0.
    private static final String OPUS01_CONTRACT0 =
            "1E0A0049BC62F27FF48DE32400000000000020000000000000000000";
    private static final String OPUS01_TICKET0 =
            "0000000000000000000000FFFFFF000000000000000000000000000000";
    // opus-01.xml, contract record 2 (STM single ticket) + ticket record 2.
    private static final String OPUS01_CONTRACT2 =
            "1E04038F80000007F481C837EC000000000000000000000000000000";
    private static final String OPUS01_TICKET2 =
            "0000010000000000000000FFFFFF000000000000000000000000000000";

    // ------------------------------------------------------------------
    // G11 — OPUS trip / event decoder
    // ------------------------------------------------------------------

    @Test
    public void opusTripDecodesRecoveredFields() {
        AtlasTrip.Opus trip = AtlasTrip.decodeOpus(hex(OPUS01_TRIP0));
        assertFalse(trip.empty);
        assertFalse(trip.truncated);
        assertNull(trip.error);
        assertEquals(7739, trip.dateDays);
        assertEquals(1279, trip.timeMinutes);
        assertEquals(0, trip.unknownX);
        assertEquals(0x19E, trip.bitmap);
        assertEquals(Integer.valueOf(5), trip.serviceProvider);
        assertEquals(Integer.valueOf(317), trip.routeNumber);
        assertEquals(Integer.valueOf(1), trip.contractPointer);
        assertEquals(20, trip.legacyOperatorId());
        assertFalse(trip.isTransferCandidate());
        assertEquals(7739, trip.firstStampDays.intValue());
        assertEquals(1279, trip.firstStampMinutes.intValue());
        assertEquals(Integer.valueOf(0), trip.simulation);
        assertEquals(Integer.valueOf(5), trip.unknownF);
        assertNull(trip.fareAmountCandidate());
    }

    @Test
    public void opusTripDecodesOtherRoute() {
        AtlasTrip.Opus trip = AtlasTrip.decodeOpus(hex(OPUS01_TRIP2));
        assertEquals(7738, trip.dateDays);
        assertEquals(973, trip.timeMinutes);
        assertEquals(Integer.valueOf(95), trip.routeNumber);
        assertEquals(20, trip.legacyOperatorId());
    }

    @Test
    public void opusTripEmptyAndShortAreSafe() {
        assertTrue(AtlasTrip.decodeOpus(new byte[]{0, 0}).empty);
        AtlasTrip.Opus shortRecord = AtlasTrip.decodeOpus(new byte[]{0x12, 0x34, 0x56});
        assertTrue(shortRecord.truncated);
        assertNotNull(shortRecord.error);
        assertTrue(shortRecord.notes.size() > 0);
    }

    @Test
    public void standardEventDecodesTransferValidationAndFare() {
        BitWriter w = new BitWriter();
        w.write(7739, 14);   // EventDateStamp
        w.write(1279, 11);   // EventTimeStamp
        int gen = (1 << 2) | (1 << 3) | (1 << 4) | (1 << 11) | (1 << 23);
        w.write(gen, 28);    // GenBmp: code, result, provider, route, price
        w.write(0x16, 8);    // EventCode: board + transfer
        w.write(0x00, 8);    // EventResult: accepted
        w.write(5, 8);       // EventServiceProvider: RTC
        w.write(317, 16);    // EventRouteNumber
        w.write(325, 16);    // EventPriceAmount
        AtlasTrip.Event event = AtlasTrip.decodeEvent(w.toBytes(29));
        assertFalse(event.truncated);
        assertEquals(0x16, event.eventCode().intValue());
        assertTrue(event.transfer());
        assertFalse(event.rejected());
        assertEquals(5, event.serviceProvider().intValue());
        assertEquals(317, event.routeNumber().intValue());
        assertEquals(325, event.priceAmount().intValue());
        assertEquals(20, legacyOperator(5));
    }

    @Test
    public void standardEventReportsRejectedAndNonTransfer() {
        BitWriter w = new BitWriter();
        w.write(6000, 14);
        w.write(500, 11);
        int gen = (1 << 2) | (1 << 3);
        w.write(gen, 28);
        w.write(0x01, 8); // board
        w.write(0x02, 8); // rejected
        AtlasTrip.Event event = AtlasTrip.decodeEvent(w.toBytes(29));
        assertFalse(event.transfer());
        assertTrue(event.rejected());
    }

    // ------------------------------------------------------------------
    // G8 — SV reload/debit logs
    // ------------------------------------------------------------------

    @Test
    public void svReloadLogDecodesAllFields() {
        byte[] logBytes = hex("0102030405"   // transaction ref
                + "0003E8"               // new balance 1000
                + "060708090A0B0C0D"     // transaction data 1
                + "0E0F1011"             // transaction data 2
                + "0007"                 // new SVTNum
                + "121314151617"         // old last-SV
                + "00");                 // check byte
        AtlasSv.SvLog log = AtlasSv.decodeReloadLog(logBytes);
        assertEquals("reload", log.kind);
        assertTrue(log.complete);
        assertEquals("0102030405", log.transactionRefHex());
        assertEquals("060708090A0B0C0D0E0F1011", log.transactionDataHex());
        assertEquals(1000, log.newBalanceValue);
        assertEquals(395016, log.amountValue);
        assertEquals(7, log.newSvtNum);
        assertEquals("121314151617", log.oldLastSvHex());
        assertEquals("00", log.checkHex());
        assertEquals(0, log.notes.size());
    }

    @Test
    public void svDebitLogDecodesAmountAndOldLastSv() {
        byte[] logBytes = hex("0064"             // signed amount 100
                + "010203040506"                 // transaction ref
                + "0708090A0B0C"                 // transaction data
                + "0003E8"                       // new balance 1000
                + "0008"                         // new SVTNum
                + "111213141516"                 // old last-SV
                + "00000000");                   // check bytes
        AtlasSv.SvLog log = AtlasSv.decodeDebitLog(logBytes);
        assertEquals("debit", log.kind);
        assertTrue(log.complete);
        assertEquals(100, log.amountValue);
        assertEquals(1000, log.newBalanceValue);
        assertEquals(8, log.newSvtNum);
        assertEquals("111213141516", log.oldLastSvHex());
        assertEquals("00000000", log.checkHex());
    }

    @Test
    public void truncatedSvLogKeepsRawAndParsedPrefix() {
        byte[] fragment = hex("0064"
                + "010203040506"
                + "0708090A0B0C"
                + "0003E8"
                + "0009");
        // 19 bytes is a complete C debit fragment but only a partial full
        // 29-byte EF record.  complete/truncated follow the expected length.
        AtlasSv.SvLog fragmentLog = AtlasSv.decodeDebitLog(fragment, 19);
        assertTrue(fragmentLog.complete);
        assertFalse(fragmentLog.truncated);
        assertEquals(19, fragmentLog.expectedLength);
        assertEquals(19, fragmentLog.raw.length);
        assertEquals(9, fragmentLog.newSvtNum);
        assertEquals(1000, fragmentLog.newBalanceValue);
        assertEquals("", fragmentLog.oldLastSvHex());
        assertTrue(fragmentLog.notes.isEmpty());

        AtlasSv.SvLog fullRecord = AtlasSv.decodeDebitLog(fragment);
        assertFalse(fullRecord.complete);
        assertTrue(fullRecord.truncated);
        assertEquals(29, fullRecord.expectedLength);
        assertEquals(19, fullRecord.raw.length);
        assertTrue(fullRecord.notes.get(0).contains("truncated"));
    }

    @Test
    public void svGetTrailingV1ReloadFragmentIsDecoded() {
        byte[] header = hex("21" + "0005" + "010203" + "AABB" + "0003E8");
        byte[] fragment = hex("0102030405" + "0003E8"
                + "060708090A0B0C0D" + "0E0F1011" + "0007");
        AtlasSv.SvGet get = AtlasSv.decodeGet(concat(header, fragment), false, 0x07);
        assertEquals(1, get.svLogs.size());
        AtlasSv.SvLog log = get.svLogs.get(0);
        assertEquals("reload", log.kind);
        assertTrue(log.complete);
        assertFalse(log.truncated);
        assertEquals(22, log.expectedLength);
        assertEquals(22, log.raw.length);
        assertEquals(7, log.newSvtNum);
        assertEquals(1000, log.newBalanceValue);
    }

    @Test
    public void svGetTrailingV2KeepsReloadAndDebitFragments() {
        byte[] header = new byte[20];
        header[8] = 0x21;
        header[9] = 0x00;
        header[10] = 0x07;
        header[17] = 0x00;
        header[18] = 0x03;
        header[19] = (byte) 0xE8;
        byte[] reload = hex("0102030405" + "0003E8"
                + "060708090A0B0C0D" + "0E0F1011" + "0007");
        byte[] debit = hex("0064" + "010203040506" + "0708090A0B0C"
                + "0002BC" + "0008");

        for (int p2 : new int[]{0x07, 0x09}) {
            AtlasSv.SvGet get = AtlasSv.decodeGet(
                    concat(concat(header, reload), debit), true, p2);
            assertEquals(2, get.svLogs.size());
            assertEquals("reload", get.svLogs.get(0).kind);
            assertEquals("debit", get.svLogs.get(1).kind);
            assertTrue("P2=0x" + Integer.toHexString(p2) + " reload complete",
                    get.svLogs.get(0).complete);
            assertTrue("P2=0x" + Integer.toHexString(p2) + " debit complete",
                    get.svLogs.get(1).complete);
            assertFalse(get.svLogs.get(0).truncated);
            assertFalse(get.svLogs.get(1).truncated);
            assertEquals(22, get.svLogs.get(0).expectedLength);
            assertEquals(19, get.svLogs.get(1).expectedLength);
            assertEquals(22, get.svLogs.get(0).raw.length);
            assertEquals(19, get.svLogs.get(1).raw.length);
            assertEquals(700, get.svLogs.get(1).newBalanceValue);
        }
    }

    // ------------------------------------------------------------------
    // G9 — contract / ticket bitfields
    // ------------------------------------------------------------------

    @Test
    public void opusContractDecodesRecoveredLayout() {
        AtlasContract.Fields f = AtlasContract.decode(
                hex(OPUS01_CONTRACT0), hex(OPUS01_TICKET0));
        assertFalse(f.empty);
        assertFalse(f.truncated);
        assertEquals(0, f.unknownA);
        assertEquals(0xF, f.contractBitmap);
        assertEquals(Integer.valueOf(5), f.provider);
        assertEquals(Integer.valueOf(0x24), f.tariff);
        assertEquals(Integer.valueOf(3), f.validityBitmap);
        assertEquals(Integer.valueOf(7729), f.startDays);
        assertEquals(Integer.valueOf(7759), f.endDays);
        assertEquals(Integer.valueOf(0x1FD), f.contractDataBitmap);
        assertEquals("1FD", f.contractDataBitmapHex());
        assertEquals(Integer.valueOf(0x23), f.counterBits);
        assertEquals(Integer.valueOf(7730), f.saleDateDays);
        assertEquals(Integer.valueOf(512), f.saleTimeMinutes);
        assertEquals("000000000", f.unknownCHex);
        assertEquals(Integer.valueOf(1), f.status);
        assertEquals("started / active", f.statusName());
        assertEquals("000000000", f.unknownDHex);
        assertEquals(0, f.ticketCount);
        assertEquals("FFFFFF", f.ticketValidityHex);
    }

    @Test
    public void opusContractSingleTicketHasCountAndSlotBits() {
        AtlasContract.Fields f = AtlasContract.decode(
                hex(OPUS01_CONTRACT2), hex(OPUS01_TICKET2));
        assertEquals(Integer.valueOf(2), f.provider);
        assertEquals(Integer.valueOf(0x1C7), f.tariff);
        assertEquals(Integer.valueOf(0), f.startDays);
        assertEquals(Integer.valueOf(0), f.endDays);
        assertEquals(Integer.valueOf(0x1FD), f.contractDataBitmap);
        assertEquals(Integer.valueOf(0x20), f.counterBits);
        assertEquals(Integer.valueOf(0), f.status);
        assertEquals("unused / not yet started", f.statusName());
        assertEquals(1, f.ticketCount);
        assertEquals(1, f.ticketCountLittleEndian16);
        assertEquals("00000100", f.ticketSlotHex);
        assertEquals("FFFFFF", f.ticketValidityHex);
    }

    @Test
    public void truncatedContractAndTicketKeepRawNotes() {
        AtlasContract.Fields f = AtlasContract.decode(
                hex("1E0A00"), hex("000001"));
        assertTrue(f.truncated);
        assertTrue(f.ticketTruncated);
        assertTrue(f.notes.size() > 0);
        assertEquals(0, f.unknownA);
        assertEquals(0xF, f.contractBitmap);
    }

    @Test
    public void contractConstructorUsesRecoveredFields() {
        Contract c = new Contract(hex(OPUS01_CONTRACT0), hex(OPUS01_TICKET0));
        assertEquals(0xF, c.getContractBitmap());
        assertEquals(0x1FD, c.getContractDataBitmap());
        assertEquals(1, c.getContractStatus());
        assertEquals(0x23, c.getCounterBits());
        assertEquals(0, c.getTicketCount());
        assertNotNull(c.getAtlasFields());
        assertEquals(5, c.getContractProvider());
        assertEquals(0x24, c.getContractTariff());
        assertEquals(20, c.getOperatorId());
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static int legacyOperator(int serviceProvider) {
        switch (serviceProvider) {
            case 2: return 8;
            case 3: return 12;
            case 4: return 16;
            case 5: return 20;
            case 6: return 24;
            case 16: return 64;
            default: return serviceProvider << 2;
        }
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** Tiny MSB-first bit writer used to synthesize an event fixture. */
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
