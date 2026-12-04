package ang3l.opus.decoder;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Host tests for {@link MifareCardCodec}.  The fixtures are synthetic
 * 16-page dumps, so a decode → encode round-trip must reproduce pages 4-15
 * exactly (page 3 is tested semantically because the OTP bitmap has several
 * equivalent encodings for the same remaining count).
 */
public class MifareCardCodecTest {

    private static final String[] FIXTURES = {
            "fixture-mifare-01-duplicate.xml",
            "fixture-mifare-02-transfer.xml",
            "fixture-mifare-04-library.xml",
            "fixture-mifare-10-1trip.xml",
            "fixture-mifare-11-subscription.xml",
            "fixture-mifare-12-stm-operator.xml",
            "fixture-mifare-13-subscription-dlu.xml",
    };

    @Test
    public void fixedAreaRoundTripsEveryFixture() {
        for (String name : FIXTURES) {
            byte[][] pages = MifareTestData.fixture(name);
            byte[] fixed = flat(pages, 5, 7);
            MifareCardCodec.FixedArea fa = MifareCardCodec.decodeFixedArea(fixed);
            byte[] encoded = new byte[12];
            MifareCardCodec.encodeFixedArea(fa, encoded);
            assertArrayEquals(name + " FixedArea", flat(pages, 5, 7), encoded);
        }
    }

    @Test
    public void tripSlotsRoundTripEveryFixture() {
        for (String name : FIXTURES) {
            byte[][] pages = MifareTestData.fixture(name);
            byte[][] work = MifareTestData.copy(pages);
            MifareCardCodec.encodeTripSlot(
                    MifareCardCodec.decodeTripSlot(work, 8), work, 8);
            MifareCardCodec.encodeTripSlot(
                    MifareCardCodec.decodeTripSlot(work, 12), work, 12);
            assertArrayEquals(name + " trip slots", flat(pages, 8, 15), flat(work, 8, 15));
        }
    }

    @Test
    public void page4RoundTripsEveryFixture() {
        for (String name : FIXTURES) {
            byte[][] pages = MifareTestData.fixture(name);
            int value = MifareCardCodec.decodePage4Value(pages[4]);
            assertArrayEquals(name + " page 4",
                    pages[4], MifareCardCodec.encodePage4(value));
        }
    }

    @Test
    public void fixedAreaFieldValues() {
        // fixture-mifare-12 page 5 = 32178220 -> product14 2142, operator 8.
        byte[][] pages = MifareTestData.fixture("fixture-mifare-12-stm-operator.xml");
        MifareCardCodec.FixedArea fa = MifareCardCodec.decodeFixedArea(flat(pages, 5, 7));
        assertEquals(3, fa.mask);
        assertEquals(2142, fa.product14);
        assertEquals(8, fa.operator8);
        assertEquals(AtlasFiles.mifareProductNumber14(pages[5]), fa.product14);
        assertEquals(0x3217, fa.legacyProduct16());
    }

    @Test
    public void tripSlotFixtureValues() {
        // fixture-mifare-10 slot 2 (pages 12-15) is a synthetic 2016-08-21
        // trip with bus 88 and tails 2B3C/4D5E.
        byte[][] pages = MifareTestData.fixture("fixture-mifare-10-1trip.xml");
        MifareCardCodec.TripSlot s = MifareCardCodec.decodeTripSlot(pages, 12);
        assertEquals(0, s.prefix6);
        assertEquals(7172, s.date14);       // 2016-08-21
        assertEquals(450, s.mins0);
        assertEquals(450, s.mins1);
        assertEquals(88, s.bus9);
        assertEquals(1290, s.code12);
        assertEquals(65, s.code8);
        assertEquals(0x2B3C, s.tail10);
        assertEquals(0x10, s.context7);
        assertEquals(20, s.operator8);
        assertEquals(0x4D5E, s.tail11);
        assertFalse(s.empty);
    }

    @Test
    public void tripSlotEncodeDecodeRoundTrip() {
        MifareCardCodec.TripSlot in = new MifareCardCodec.TripSlot();
        in.prefix6 = 2;
        in.date14 = 12345;
        in.mins0 = 700;
        in.mins1 = 701;
        in.bus9 = 511;
        in.code12 = 4095;
        in.code8 = 255;
        in.reserved8 = 0;
        in.tail10 = 0xBEEF;
        in.context7 = 0x11;
        in.operator8 = 200;
        in.reserved1 = 0;
        in.tail11 = 0x1234;

        byte[][] pages = MifareCardCodec.blankPages();
        MifareCardCodec.encodeTripSlot(in, pages, 8);
        MifareCardCodec.TripSlot out = MifareCardCodec.decodeTripSlot(pages, 8);

        assertEquals(in.prefix6, out.prefix6);
        assertEquals(in.date14, out.date14);
        assertEquals(in.mins0, out.mins0);
        assertEquals(in.mins1, out.mins1);
        assertEquals(in.bus9, out.bus9);
        assertEquals(in.code12, out.code12);
        assertEquals(in.code8, out.code8);
        assertEquals(in.tail10, out.tail10);
        assertEquals(in.context7, out.context7);
        assertEquals(in.operator8, out.operator8);
        assertEquals(in.tail11, out.tail11);
    }

    @Test
    public void page3RemainingRoundTrips() {
        for (int remaining = 0; remaining <= 12; remaining++) {
            byte[] page3 = MifareCardCodec.encodePage3(remaining, 16, false, false);
            assertEquals("remaining " + remaining,
                    remaining, MifareCardCodec.decodeRemaining(page3, 16));
        }
    }

    @Test
    public void page3FullAndSpecialStates() {
        byte[] full = MifareCardCodec.encodePage3(2, 2, false, false);
        assertTrue(MifareCardCodec.allZero(full));
        assertEquals(2, MifareCardCodec.decodeRemaining(full, 2));

        byte[] subscription = MifareCardCodec.encodePage3(0, 2, true, false);
        assertEquals("80000000", MifareCardCodec.hex(subscription));

        byte[] exhausted = MifareCardCodec.encodePage3(0, 2, false, true);
        assertEquals("FFFFFFFF", MifareCardCodec.hex(exhausted));
        assertEquals(0, MifareCardCodec.decodeRemaining(exhausted, 2));
    }

    @Test
    public void page3UsedCountMatchesFixture() {
        // fixture-mifare-10 page 3 = 00000002 -> one trip used, one left.
        byte[][] pages = MifareTestData.fixture("fixture-mifare-10-1trip.xml");
        assertEquals(1, MifareCardCodec.decodeRemaining(pages[3], 2));

        // 00000003 -> two used, zero left.
        assertEquals(0, MifareCardCodec.decodeRemaining(MifareCardCodec.bytes("00000003"), 2));
        // FFFFFFFF -> exhausted.
        assertEquals(0, MifareCardCodec.decodeRemaining(MifareCardCodec.bytes("FFFFFFFF"), 2));
    }

    @Test
    public void crcAMatchesIso14443a() {
        // Command CRC for READ page 0, and the response CRC [ 01 FC ] for a
        // synthetic 16-page identity prefix.
        assertEquals("02A8",
                MifareCardCodec.hex(MifareCardCodec.crcA(MifareCardCodec.bytes("3000"))));
        assertEquals("01FC", MifareCardCodec.hex(MifareCardCodec.crcA(
                MifareCardCodec.bytes("04A0103C112233444448E000000000FF"))));
    }

    @Test
    public void fullImageRoundTripsExceptPage3() {
        for (String name : FIXTURES) {
            byte[][] pages = MifareTestData.fixture(name);
            byte[][] work = MifareTestData.copy(pages);

            byte[] fixed = new byte[12];
            MifareCardCodec.encodeFixedArea(
                    MifareCardCodec.decodeFixedArea(flat(work, 5, 7)), fixed);
            for (int i = 0; i < 3; i++) {
                work[5 + i] = Arrays.copyOfRange(fixed, i * 4, i * 4 + 4);
            }
            work[4] = MifareCardCodec.encodePage4(
                    MifareCardCodec.decodePage4Value(work[4]));
            MifareCardCodec.encodeTripSlot(
                    MifareCardCodec.decodeTripSlot(work, 8), work, 8);
            MifareCardCodec.encodeTripSlot(
                    MifareCardCodec.decodeTripSlot(work, 12), work, 12);

            assertArrayEquals(name + " pages 4-15",
                    flat(pages, 4, 15), flat(work, 4, 15));
        }
    }

    private static byte[] flat(byte[][] pages, int from, int to) {
        byte[] out = new byte[(to - from + 1) * 4];
        for (int i = from; i <= to; i++) {
            System.arraycopy(pages[i], 0, out, (i - from) * 4, 4);
        }
        return out;
    }
}
