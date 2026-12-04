package ang3l.opus.decoder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * G15.14 host tests for the decode-before-write dry run.
 *
 * <p>The warnings are advisory: {@link MifareWritePlan#analyze} must report
 * what would change and which NXP lock bits protect it, but must never throw
 * or claim that the write is blocked.
 */
public class MifareWritePlanTest {

    private static final String DUPLICATE = "fixture-mifare-01-duplicate.xml";
    private static final String LIBRARY = "fixture-mifare-04-library.xml";

    @Test
    public void nxpLockMapUsesE0FaAndLock1Bits() {
        // fixture-mifare-01 page 2 = D0 48 E0 00: E0 locks pages 5-7.
        boolean[] e0 = MifareWritePlan.lockedPages(MifareTestData.hex("D048E000"));
        for (int page = 0; page < 3; page++) assertTrue("page " + page, e0[page]);
        assertFalse(e0[3]);
        assertFalse(e0[4]);
        assertTrue(e0[5]);
        assertTrue(e0[6]);
        assertTrue(e0[7]);
        for (int page = 8; page < 16; page++) assertFalse("page " + page, e0[page]);

        // fixture-mifare-04 page 2 = 42 48 FA 00: FA locks pages 3-7.
        boolean[] fa = MifareWritePlan.lockedPages(MifareTestData.hex("4248FA00"));
        for (int page = 0; page <= 7; page++) assertTrue("page " + page, fa[page]);
        for (int page = 8; page < 16; page++) assertFalse("page " + page, fa[page]);

        // lock1 bits 0-7 map directly to pages 8-15.
        boolean[] lock1 = MifareWritePlan.lockedPages(MifareTestData.hex("0000E0A5"));
        assertTrue(lock1[8]);   // bit 0
        assertFalse(lock1[9]);  // bit 1
        assertTrue(lock1[10]);  // bit 2
        assertFalse(lock1[11]);
        assertFalse(lock1[12]);
        assertTrue(lock1[13]);  // bit 5
        assertFalse(lock1[14]);
        assertTrue(lock1[15]);  // bit 7
        assertTrue(lock1[5]);
        assertTrue(lock1[6]);
        assertTrue(lock1[7]);
    }

    @Test
    public void identicalEmptyImageHasNoWarnings() {
        byte[][] empty = MifareTestData.blankPages();
        MifareWritePlan.Result result = MifareWritePlan.analyze(empty, empty);

        assertFalse(result.hasWarnings());
        assertTrue(result.warnings.isEmpty());
        assertTrue(result.changedPages.isEmpty());
        assertTrue(result.lockedPages.isEmpty());
        assertEquals(0, result.existingTripRecords);
        assertTrue(result.summary().contains("No page changes"));
        assertTrue(result.summary().contains("No unknown/reserved bytes"));
        assertTrue(result.summary().contains("not blocked"));
    }

    @Test
    public void page4OverwriteIsWarned() {
        byte[][] existing = MifareTestData.blankPages();
        existing[4] = MifareTestData.hex("00010001");
        MifareWritePlan.Result result = MifareWritePlan.analyze(
                existing, MifareTestData.blankPages());

        assertEquals(1, result.warnings.size());
        assertTrue(result.warnings.get(0).contains("page 4"));
        assertTrue(result.changedPages.contains(4));
    }

    @Test
    public void page10CardTailOverwriteIsWarned() {
        byte[][] existing = MifareTestData.blankPages();
        existing[10] = MifareTestData.hex("1234ABCD");
        MifareWritePlan.Result result = MifareWritePlan.analyze(
                existing, MifareTestData.blankPages());

        assertEquals(1, result.warnings.size());
        assertTrue(result.warnings.get(0).contains("page 10 card-level tail"));
        assertTrue(result.warnings.get(0).contains("0xABCD"));
        assertTrue(result.changedPages.contains(10));
    }

    @Test
    public void page7CertificateOverwriteIsWarned() {
        byte[][] existing = MifareTestData.blankPages();
        existing[7] = MifareTestData.hex("A1B2C3D4");
        MifareWritePlan.Result result = MifareWritePlan.analyze(
                existing, MifareTestData.blankPages());

        assertEquals(1, result.warnings.size());
        assertTrue(result.warnings.get(0).contains("page 7 certificate"));
        assertTrue(result.warnings.get(0).contains("A1B2C3D4"));
        assertTrue(result.changedPages.contains(7));
    }

    @Test
    public void fixedAreaProductChangeIsWarned() {
        byte[][] existing = MifareTestData.blankPages();
        existing[5] = MifareTestData.hex("30DF0523"); // product14 892
        byte[][] planned = MifareTestData.blankPages();
        planned[5] = MifareTestData.hex("30DF4523");  // product14 893

        MifareWritePlan.Result result = MifareWritePlan.analyze(existing, planned);
        assertEquals(1, result.warnings.size());
        assertTrue(result.warnings.get(0).contains("FixedArea product changes"));
        assertTrue(result.warnings.get(0).contains("892"));
        assertTrue(result.warnings.get(0).contains("893"));
        assertTrue(result.changedPages.contains(5));
    }

    @Test
    public void usedCardWarningIsNonBlocking() {
        byte[][] existing = MifareTestData.fixture(DUPLICATE);
        MifareWritePlan.Result result = MifareWritePlan.analyze(
                existing, MifareTestData.copy(existing));

        assertEquals(2, result.existingTripRecords);
        assertEquals(1, result.warnings.size());
        assertTrue(result.warnings.get(0).contains("2 trip record(s)"));
        assertTrue(result.warnings.get(0).contains("can invalidate"));
        assertTrue(result.changedPages.isEmpty());
        // E0 still protects the FixedArea pages, but nothing is blocked.
        assertTrue(result.lockedPages.contains(5));
        assertTrue(result.lockedPages.contains(6));
        assertTrue(result.lockedPages.contains(7));
        assertTrue(result.summary().contains("not blocked"));
    }

    @Test
    public void faLockedCardReportsCertificatePagesAsLocked() {
        byte[][] existing = MifareTestData.fixture(LIBRARY);
        MifareWritePlan.Result result = MifareWritePlan.analyze(
                existing, MifareTestData.copy(existing));

        for (int page = 3; page <= 7; page++) {
            assertTrue("page " + page, result.lockedPages.contains(page));
        }
        assertFalse(result.lockedPages.contains(8));
    }
}
