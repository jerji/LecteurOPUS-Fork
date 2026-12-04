package ang3l.opus.decoder;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Calendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * G15.16 host tests for the MIFARE variant fixtures.
 *
 * <p>All cards start from a committed synthetic 16-page dump; the derived
 * images only change the page-3 OTP bitmap to exercise a state the corpus
 * does not contain (a pristine card, or three remaining tickets).
 */
public class MifareVariantFixtureTest {

    private static final String DUPLICATE = "fixture-mifare-01-duplicate.xml";
    private static final String TRANSFER = "fixture-mifare-02-transfer.xml";
    private static final String LIBRARY = "fixture-mifare-04-library.xml";
    private static final String ONE_TRIP = "fixture-mifare-10-1trip.xml";
    private static final String SUBSCRIPTION = "fixture-mifare-11-subscription.xml";
    private static final String SUBSCRIPTION_DLU = "fixture-mifare-13-subscription-dlu.xml";

    @Before
    public void loadProductMap() throws IOException {
        Contract.setProductMap(AtlasProductMap.parseXml(
                read(productCodesXml())));
    }

    @After
    public void clearProductMap() {
        Contract.setProductMap(null);
    }

    @Test
    public void emptyNewCardReportsTheFullProductCount() {
        byte[][] pages = MifareTestData.copy(MifareTestData.fixture(LIBRARY));
        pages[3] = MifareTestData.hex("00000000"); // no OTP bit burned

        Contract contract = MifareTestData.contract(pages);
        assertEquals("4 billets PROMO", contract.getProductName());
        assertEquals(980, contract.getProductNumber14());
        assertEquals(4, contract.getNbTicket());
        assertTrue(contract.isValid());
        assertFalse(contract.isSubscription());
    }

    @Test
    public void usedTicketCardConsumesOneOfTwoTickets() {
        Contract contract = MifareTestData.contract(
                MifareTestData.fixture(ONE_TRIP));

        // page 3 = 00000002: one bit burned, one ticket left of two.
        assertEquals("2 free bill 150", contract.getProductName());
        assertEquals(1191, contract.getProductNumber14());
        assertEquals(1, contract.getNbTicket());
        assertTrue(contract.isValid());
        assertFalse(contract.isSubscription());
    }

    @Test
    public void oneTripProductReportsOneRemaining() {
        byte[][] pages = MifareTestData.copy(MifareTestData.fixture(DUPLICATE));
        pages[3] = MifareTestData.hex("00000000");

        Contract contract = MifareTestData.contract(pages);
        assertEquals("regular ticket", contract.getProductName());
        assertEquals(893, contract.getProductNumber14());
        assertEquals(1, contract.getNbTicket());
        assertTrue(contract.isValid());
    }

    @Test
    public void twoTripProductReportsTwoRemaining() {
        byte[][] pages = MifareTestData.copy(MifareTestData.fixture(ONE_TRIP));
        pages[3] = MifareTestData.hex("00000000");

        Contract contract = MifareTestData.contract(pages);
        assertEquals("2 free bill 150", contract.getProductName());
        assertEquals(2, contract.getNbTicket());
        assertTrue(contract.isValid());
    }

    @Test
    public void threeTicketDerivedVariantUsesTheUnaryBitmap() {
        byte[][] pages = MifareTestData.copy(MifareTestData.fixture(LIBRARY));
        // Three leading zero bits (available) then one burned bit.
        pages[3] = MifareTestData.hex("00000008");

        Contract contract = MifareTestData.contract(pages);
        assertEquals("4 billets PROMO", contract.getProductName());
        assertEquals(3, contract.getNbTicket());
        assertTrue(contract.isValid());
    }

    @Test
    public void subscriptionWithDluReportsDatesAndNoTickets() {
        Card card = MifareTestData.card(
                MifareTestData.fixture(SUBSCRIPTION_DLU));
        Contract contract = card.getContract().get(0);

        assertTrue(contract.isSubscription());
        assertFalse(contract.isValid());
        assertEquals(0, contract.getNbTicket());
        assertEquals(7145, contract.getDdvDays()); // 2016-07-25
        assertEquals(7669, contract.getDluDays()); // 2017-12-31
        assertEquals("25/07/2016", Utils.DateToStringNumber(contract.getDdv()));
        assertEquals("31/12/2017", Utils.DateToStringNumber(contract.getDlu()));

        assertEquals(2, card.getTrip().size());
        for (Trip trip : card.getTrip()) {
            assertFalse(trip.getTransfer());
        }

        // mifare-11 is the other non-zero DLU sample (2040-03-31).
        Contract longDlu = MifareTestData.contract(
                MifareTestData.fixture(SUBSCRIPTION));
        assertEquals(15795, longDlu.getDluDays());
        assertEquals("31/03/2040", Utils.DateToStringNumber(longDlu.getDlu()));
    }

    @Test
    public void transferSlotKeepsItsExplicitContextFlag() {
        Card card = MifareTestData.card(MifareTestData.fixture(TRANSFER));
        assertEquals(2, card.getTrip().size());

        Trip newest = card.getTrip().get(0);
        assertEquals("22/04/2032", Utils.DateToStringNumber(newest.getDateTime()));
        assertEquals("09:45", Utils.TimeToString(newest.getDateTime()));
        assertTrue(newest.getTransfer());
        assertEquals(20, newest.getOperatorId());
        assertEquals(57, newest.getBusId());

        Trip previous = card.getTrip().get(1);
        assertEquals("22/04/2032", Utils.DateToStringNumber(previous.getDateTime()));
        assertEquals("09:12", Utils.TimeToString(previous.getDateTime()));
        assertFalse(previous.getTransfer());
        assertEquals(12, previous.getBusId());
    }

    @Test
    public void duplicateRecordsAreBothDecoded() {
        Card card = MifareTestData.card(MifareTestData.fixture(DUPLICATE));
        assertEquals(2, card.getTrip().size());

        Trip first = card.getTrip().get(0);
        Trip second = card.getTrip().get(1);
        assertEquals("15/03/2032", Utils.DateToStringNumber(first.getDateTime()));
        assertEquals("10:15", Utils.TimeToString(first.getDateTime()));
        assertEquals(Utils.DateToStringNumber(first.getDateTime()),
                Utils.DateToStringNumber(second.getDateTime()));
        assertEquals(Utils.TimeToString(first.getDateTime()),
                Utils.TimeToString(second.getDateTime()));
        assertEquals(20, first.getOperatorId());
        assertEquals(42, first.getBusId());
        assertEquals(20, second.getOperatorId());
        assertEquals(42, second.getBusId());
        assertFalse(first.getTransfer());
        assertFalse(second.getTransfer());
    }

    @Test
    public void ddvIsNotAfterTheEarliestTripAndDluIsNotBeforeTheLatest() {
        for (String fixture : new String[]{SUBSCRIPTION, SUBSCRIPTION_DLU}) {
            Card card = MifareTestData.card(MifareTestData.fixture(fixture));
            Contract contract = card.getContract().get(0);
            assertNotNull(fixture, contract.getDdv());
            assertNotNull(fixture, contract.getDlu());

            Calendar earliest = null;
            Calendar latest = null;
            for (Trip trip : card.getTrip()) {
                Calendar when = trip.getDateTime();
                if (when == null) continue;
                if (earliest == null || when.before(earliest)) earliest = when;
                if (latest == null || when.after(latest)) latest = when;
            }
            assertNotNull(fixture, earliest);
            assertNotNull(fixture, latest);
            assertFalse(fixture + ": DDV is after the earliest trip",
                    contract.getDdv().after(earliest));
            assertFalse(fixture + ": DLU is before the latest trip",
                    contract.getDlu().before(latest));
        }
    }

    private static File productCodesXml() {
        File file = repoFile("app/src/main/res/xml/product_codes.xml");
        if (file == null) {
            file = repoFile(
                    "projects/lecteur-opus/OpusDecoder/app/src/main/res/xml/product_codes.xml");
        }
        if (file == null) {
            throw new AssertionError("product_codes.xml not found from "
                    + System.getProperty("user.dir"));
        }
        return file;
    }

    private static File repoFile(String path) {
        File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
        for (int depth = 0; depth < 8 && dir != null; depth++) {
            File candidate = new File(dir, path);
            if (candidate.isFile()) return candidate;
            dir = dir.getParentFile();
        }
        return null;
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
