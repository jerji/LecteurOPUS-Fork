package ang3l.opus.decoder;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * G15.17 / G15.18 host tests for the MIFARE FixedArea and identity fields.
 *
 * <p>The fixtures are synthetic 16-page dumps under
 * {@code app/src/test/resources/cards/}.  {@link Mifare} cannot be
 * instantiated on a plain JVM (it calls {@code android.util.Log}/{@code Xml}),
 * so the same decode is built from {@link Contract} and {@link AtlasFiles}.
 */
public class MifareFieldsTest {

    private static final String DUPLICATE = "fixture-mifare-01-duplicate.xml";
    private static final String TRANSFER = "fixture-mifare-02-transfer.xml";
    private static final String ONE_TRIP = "fixture-mifare-10-1trip.xml";
    private static final String SUBSCRIPTION = "fixture-mifare-11-subscription.xml";
    private static final String STM = "fixture-mifare-12-stm-operator.xml";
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
    public void fourteenBitProductAndIssuerSplitAreDecoded() {
        Contract first = MifareTestData.contract(MifareTestData.fixture(DUPLICATE));
        Contract second = MifareTestData.contract(MifareTestData.fixture(TRANSFER));

        // Both cards collapse to the same legacy 16-bit app code ...
        assertEquals(0x30DF, first.getProductCode());
        assertEquals(0x30DF, second.getProductCode());
        // ... but the real 14-bit NumeroProduit distinguishes them.
        assertEquals(893, first.getProductNumber14());
        assertEquals(892, second.getProductNumber14());
        assertEquals(893, first.getProductLookupCode());
        assertEquals(892, second.getProductLookupCode());

        assertEquals(5, first.getNetwork6());
        assertEquals(0, first.getBitTest());
        assertEquals(35, first.getSeller7());
        assertEquals(20, first.getOperatorId());
        assertEquals(20, AtlasFiles.mifareOperatorId(MifareTestData.fixture(DUPLICATE)[5]));

        Contract stm = MifareTestData.contract(MifareTestData.fixture(STM));
        assertEquals(2142, stm.getProductNumber14());
        assertEquals(2, stm.getNetwork6());
        assertEquals(32, stm.getSeller7());
        assertEquals(8, stm.getOperatorId());
    }

    @Test
    public void fullUidAndBothBccBytesAreDecoded() {
        byte[][] pages = MifareTestData.fixture(DUPLICATE);
        byte[] uid = AtlasFiles.mifareUid(pages);
        assertNotNull(uid);
        assertEquals(7, uid.length);
        assertEquals("04A01011223344", MifareTestData.hex(uid));
        assertTrue(AtlasFiles.mifareBcc0Valid(pages));
        assertTrue(AtlasFiles.mifareBcc1Valid(pages));

        Card card = MifareTestData.card(pages);
        assertArrayEquals(uid, card.getUid());
        assertTrue(card.isUidBcc0Valid());
        assertTrue(card.isUidBcc1Valid());

        // A flipped BCC byte must be reported, not silently accepted.
        byte[][] broken = MifareTestData.copy(pages);
        broken[0][3] ^= (byte) 0xFF;
        broken[2][0] ^= (byte) 0xFF;
        assertFalse(AtlasFiles.mifareBcc0Valid(broken));
        assertFalse(AtlasFiles.mifareBcc1Valid(broken));
    }

    @Test
    public void ddvAndDluAreDecodedFromTheFixedAreaPage6() {
        Contract subscription = MifareTestData.contract(
                MifareTestData.fixture(SUBSCRIPTION));
        assertEquals(7274, subscription.getDdvDays());  // 2016-12-01
        assertEquals(15795, subscription.getDluDays()); // 2040-03-31
        assertTrue(subscription.hasDdv());
        assertTrue(subscription.hasDlu());
        assertNotNull(subscription.getDdv());
        assertNotNull(subscription.getDlu());
        assertEquals("01/12/2016", Utils.DateToStringNumber(subscription.getDdv()));
        assertEquals("31/03/2040", Utils.DateToStringNumber(subscription.getDlu()));
        assertEquals(subscription.getDdv(), subscription.getValidityStart());
        assertEquals(subscription.getDlu(), subscription.getValidityEnd());

        // Only DDV is set on the 1-trip/2-ticket card; zero must stay absent.
        Contract oneTrip = MifareTestData.contract(MifareTestData.fixture(ONE_TRIP));
        assertEquals(7125, oneTrip.getDdvDays()); // 2016-07-05
        assertEquals(-1, oneTrip.getDluDays());
        assertNull(oneTrip.getDlu());
        assertEquals("05/07/2016", Utils.DateToStringNumber(oneTrip.getDdv()));

        Contract dlu = MifareTestData.contract(MifareTestData.fixture(SUBSCRIPTION_DLU));
        assertEquals(7145, dlu.getDdvDays()); // 2016-07-25
        assertEquals(7669, dlu.getDluDays()); // 2017-12-31
        assertEquals("25/07/2016", Utils.DateToStringNumber(dlu.getDdv()));
        assertEquals("31/12/2017", Utils.DateToStringNumber(dlu.getDlu()));
    }

    @Test
    public void g18MifareOperatorRoleAndProductLookupAreExposed() {
        Contract rtc = MifareTestData.contract(MifareTestData.fixture(DUPLICATE));
        assertEquals(20, rtc.getOperatorId());
        assertEquals(20, rtc.getRawOperatorId());
        assertEquals(20, rtc.getProductOperatorId());
        assertNotNull(rtc.getOperatorRole());
        assertTrue(rtc.getOperatorRole().contains("issuer/network"));
        assertTrue(rtc.getOperatorRole().contains("not necessarily the trip operator"));
        assertEquals("regular ticket", rtc.getProductName());

        Contract stm = MifareTestData.contract(MifareTestData.fixture(STM));
        assertEquals(8, stm.getOperatorId());
        assertEquals(8, stm.getProductOperatorId());
        assertEquals(2142, stm.getProductLookupCode());
        assertEquals("STM-2 trips-OC", stm.getProductName());
    }

    @Test
    public void ntagPageThreeGateDisablesTheTicketBitmapDecode() {
        byte[][] pages = MifareTestData.copy(MifareTestData.fixture(DUPLICATE));
        pages[3] = MifareTestData.hex("E1102000"); // NTAG Capability Container

        Contract ntag = MifareTestData.contract(pages, false);
        assertFalse(ntag.isPage3TicketBitmapDecoded());
        assertTrue(ntag.isPage3CapabilityContainer());
        assertEquals(0, ntag.getNbTicket());
        assertFalse(ntag.isValid());
        // The FixedArea identity/product stays available on NTAG.
        assertEquals(893, ntag.getProductNumber14());
        assertEquals(20, ntag.getOperatorId());

        // The classic/no-GET_VERSION path keeps decoding page 3.
        byte[][] classic = MifareTestData.copy(pages);
        classic[3] = MifareTestData.hex("00000000");
        Contract oldPath = MifareTestData.contract(classic, true);
        assertTrue(oldPath.isPage3TicketBitmapDecoded());
        assertFalse(oldPath.isPage3CapabilityContainer());
        assertEquals(1, oldPath.getNbTicket());
        assertTrue(oldPath.isValid());
    }

    @Test
    public void getVersionFamilySelectsThePageThreeRole() {
        byte[] ultralight = MifareTestData.hex("0004030101000B03");
        byte[] ntag = MifareTestData.hex("0004040101000B03");
        assertTrue(AtlasFiles.mifarePage3IsTicketBitmap(ultralight));
        assertFalse(AtlasFiles.mifarePage3IsTicketBitmap(ntag));
        assertTrue(AtlasFiles.mifarePage3IsTicketBitmap(null));
        assertTrue(AtlasFiles.mifarePage3IsTicketBitmap(MifareTestData.hex("0004")));

        assertEquals("MIFARE Ultralight/EV1", AtlasFiles.mifareTagFamily(ultralight));
        assertEquals("NTAG", AtlasFiles.mifareTagFamily(ntag));
        assertEquals("NXP family 0x01",
                AtlasFiles.mifareTagFamily(MifareTestData.hex("0004010101000B03")));
        assertNull(AtlasFiles.mifareTagFamily(null));
        assertNull(AtlasFiles.mifareTagFamily(MifareTestData.hex("0004")));
    }

    @Test
    public void cardJsonKeepsLegacyCodeAndAddsMifareIdentityFields() {
        Card card = MifareTestData.card(MifareTestData.fixture(DUPLICATE));
        String json = card.rawJson();

        assertTrue(json.contains("\"productCode\":\"30DF\""));
        assertTrue(json.contains("\"productNumber14\":893"));
        assertTrue(json.contains("\"productNumberHex\":\"037D\""));
        assertTrue(json.contains("\"uid\":\"04:A0:10:11:22:33:44\""));
        assertTrue(json.contains("\"uidHex\":\"04A01011223344\""));
        assertTrue(json.contains("\"uidByteCount\":7"));
        assertTrue(json.contains("\"uidBcc0Valid\":true"));
        assertTrue(json.contains("\"uidBcc1Valid\":true"));
        assertTrue(json.contains("\"legacyOperatorId\":20"));
        assertTrue(json.contains("\"operatorRole\":\"issuer/network"));
        assertTrue(json.contains("\"page3TicketBitmapDecoded\":true"));
    }

    @Test
    public void cardJsonExposesDdvAndDluOnlyWhenSet() {
        Card subscription = MifareTestData.card(
                MifareTestData.fixture(SUBSCRIPTION));
        String json = subscription.rawJson();
        assertTrue(json.contains("\"subscription\":true"));
        assertTrue(json.contains("\"ddvDays\":7274"));
        assertTrue(json.contains("\"ddvDate\":\"01/12/2016\""));
        assertTrue(json.contains("\"dluDays\":15795"));
        assertTrue(json.contains("\"dluDate\":\"31/03/2040\""));

        Card oneTrip = MifareTestData.card(MifareTestData.fixture(ONE_TRIP));
        String oneTripJson = oneTrip.rawJson();
        assertTrue(oneTripJson.contains("\"ddvDays\":7125"));
        assertFalse(oneTripJson.contains("\"dluDays\""));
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
