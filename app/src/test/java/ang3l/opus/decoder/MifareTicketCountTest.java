package ang3l.opus.decoder;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * MIFARE page 3 is the NXP OTP ticket bitmap.  The all-zero state means no
 * ticket has been consumed yet, so the remaining count is the product's total
 * ("ZoneA 2trips*" -> 2), not zero.
 *
 * <p>The raw pages below are synthetic: page 5 = {@code 3293C120}
 * (product14 2639), page 10 = {@code 1234ABCD}.  No phone or card was used.
 */
public class MifareTicketCountTest {

    private static final String PAGE5_2TRIP = "3293C120";
    private static final String PAGE6 = "AAB80000";
    private static final String PAGE10 = "1234ABCD";

    @Before
    public void loadProductMap() throws IOException {
        Contract.setProductMap(AtlasProductMap.parseXml(read(productCodesXml())));
    }

    @After
    public void clearProductMap() {
        Contract.setProductMap(null);
    }

    @Test
    public void fullTwoTripCardReportsTwoRemaining() {
        Contract c = contract(PAGE5_2TRIP, "00000000");
        assertEquals("ZoneA 2trips*", c.getProductName());
        assertEquals(2, c.getNbTicket());
        assertTrue(c.isValid());
    }

    @Test
    public void oneTripUsedReportsOneRemaining() {
        Contract c = contract(PAGE5_2TRIP, "00000002");
        assertEquals(1, c.getNbTicket());
        assertTrue(c.isValid());
    }

    @Test
    public void twoTripsUsedReportsZeroRemaining() {
        Contract c = contract(PAGE5_2TRIP, "FFFFFFFF");
        assertEquals(0, c.getNbTicket());
        assertTrue(c.isValid());
    }

    @Test
    public void fullSingleTripCardReportsOneRemaining() {
        // 30DF0523 -> product14 892 -> "regular ticket" (single trip).
        Contract c = contract("30DF0523", "00000000");
        assertEquals(1, c.getNbTicket());
        assertTrue(c.isValid());
    }

    @Test
    public void fullTwoFreeTicketCardReportsTwoRemaining() {
        // 3129C520 -> product14 1191 -> "2 free bill 150".
        Contract c = contract("3129C520", "00000000");
        assertEquals(2, c.getNbTicket());
        assertTrue(c.isValid());
    }

    private static Contract contract(String page5, String page3) {
        return new Contract(hex(page3), hex("00000000"), hex(page5),
                hex(PAGE6), hex(PAGE10), true);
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

    private static byte[] hex(String value) {
        int len = value.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) ((Character.digit(value.charAt(i), 16) << 4)
                    + Character.digit(value.charAt(i + 1), 16));
        }
        return out;
    }
}
