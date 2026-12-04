package ang3l.opus.decoder;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Plain-JVM checks for the recovered ATLAS catalog + SV decoders.
 *
 * <p>These run without a card and without Android; they lock in the byte
 * layouts documented in docs/atlas/04-stored-value.md and 06-atr-fci.md.
 */
public class AtlasDecodeTest {

    @Test
    public void svGetV1ParsesHeader() {
        byte[] data = {
                0x21,              // KVC
                0x00, 0x05,        // SVTNum
                0x01, 0x02, 0x03,  // last-SV (v1 = 3 bytes)
                (byte) 0xAA, (byte) 0xBB, // challenge
                0x00, 0x03, (byte) 0xE8  // balance = 1000
        };
        AtlasSv.SvGet get = AtlasSv.decodeGet(data, false);
        assertEquals(0x21, get.kvc);
        assertEquals(5, get.svtNum);
        assertEquals("010203", AtlasCatalog.hex(get.lastSv));
        assertEquals("AABB", AtlasCatalog.hex(get.challenge));
        assertEquals(1000, get.balanceValue);
        assertEquals("0003E8", AtlasCatalog.hex(get.balance));
    }

    @Test
    public void svGetV2ParsesHeader() {
        byte[] data = new byte[20];
        for (int i = 0; i < 8; i++) data[i] = (byte) (0x10 + i); // challenge
        data[8] = 0x21;                                            // KVC
        data[9] = 0x00; data[10] = 0x07;                           // SVTNum
        for (int i = 0; i < 6; i++) data[11 + i] = (byte) (0x20 + i); // last-SV
        data[17] = 0x00; data[18] = 0x00; data[19] = 0x2A;         // balance 42
        AtlasSv.SvGet get = AtlasSv.decodeGet(data, true);
        assertEquals(7, get.svtNum);
        assertEquals("1011121314151617", AtlasCatalog.hex(get.challenge));
        assertEquals("202122232425", AtlasCatalog.hex(get.lastSv));
        assertEquals(42, get.balanceValue);
    }

    @Test
    public void shortSvGetIsReportedNotThrown() {
        AtlasSv.SvGet get = AtlasSv.decodeGet(new byte[]{0x21, 0x00}, false);
        assertEquals(-1, get.kvc);
        assertEquals(1, get.notes.size());
        assertTrue(get.notes.get(0).contains("needs 11"));
    }

    @Test
    public void amountUsesCalypsoSignEncoding() {
        assertEquals(0, AtlasSv.amountValue(new byte[]{0, 0, 0}));
        assertEquals(1, AtlasSv.amountValue(new byte[]{0, 0, 1}));
        assertEquals(-1, AtlasSv.amountValue(new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF}));
        assertEquals(-8388608, AtlasSv.amountValue(new byte[]{(byte) 0x80, 0, 0}));
        assertEquals(8388607, AtlasSv.amountValue(new byte[]{0x7F, (byte) 0xFF, (byte) 0xFF}));
        assertEquals(0x1234, AtlasSv.amountValue16(new byte[]{0x12, 0x34}));
        assertEquals(-1, AtlasSv.amountValue16(new byte[]{(byte) 0xFF, (byte) 0xFF}));
    }

    @Test
    public void svReloadV1DecodesMacInput() {
        byte[] apdu = new byte[5 + 23];
        apdu[0] = 0x00; apdu[1] = (byte) 0xB8; apdu[2] = 0x00; apdu[3] = 0x07;
        apdu[4] = 23;
        for (int i = 0; i < 23; i++) apdu[5 + i] = (byte) (i + 1);
        List<String> lines = AtlasSv.decodeCommand(apdu);
        String joined = join(lines);
        assertTrue(joined.contains("amount to add"));
        // v1 MAC input = [INS P1 P2 Lc] + payload[0..17] = 22 bytes.
        assertTrue(joined.contains("MAC input: B8000717" +
                "0102030405060708090A0B0C0D0E0F101112"));
    }

    @Test
    public void svDebitV2DecodesMacInput() {
        byte[] apdu = new byte[5 + 25];
        apdu[0] = 0x00; apdu[1] = (byte) 0xBA; apdu[2] = 0x01; apdu[3] = 0x09;
        apdu[4] = 25;
        for (int i = 0; i < 25; i++) apdu[5 + i] = (byte) (i + 1);
        List<String> lines = AtlasSv.decodeCommand(apdu);
        String joined = join(lines);
        // v2 MAC input = [03][INS P1 P2 Lc] + payload[0..14] = 20 bytes.
        assertTrue(joined.contains("MAC input: 03BA010919"));
    }

    @Test
    public void atrFindsSomaAtlasFingerprint() {
        byte[] atr = {
                0x3B, 0x1B, 0x11,
                0x53, 0x4F, 0x4D, 0x41, 0x54, 0x4C, 0x41, 0x53, 0x32, 0x30, 0x30
        };
        List<String> lines = AtlasCatalog.decodeAtr(atr);
        String joined = join(lines);
        assertTrue(joined.contains("SOMATLAS200"));
        assertTrue(joined.contains("SOMA Atlas 200"));
    }

    @Test
    public void historicalOnlyBytesStillFingerprint() {
        byte[] hist = {
                0x53, 0x4F, 0x4D, 0x41, 0x54, 0x4C, 0x41, 0x53, 0x32, 0x30, 0x30
        };
        String joined = join(AtlasCatalog.decodeAtr(hist));
        assertTrue(joined.contains("historical bytes (no ATR header)"));
        assertTrue(joined.contains("SOMA Atlas 200"));
    }

    @Test
    public void fcpTlvParsesFileSizeAndFid() {
        byte[] fcp = {
                0x62, 0x0B,
                (byte) 0x80, 0x02, 0x00, 0x3A,
                (byte) 0x82, 0x01, 0x28,
                (byte) 0x83, 0x02, 0x20, 0x01
        };
        String joined = join(AtlasCatalog.parseTlv(fcp));
        assertTrue(joined.contains("FCP template"));
        assertTrue(joined.contains("file size"));
        assertTrue(joined.contains("= 58"));
        assertTrue(joined.contains("FID 2001"));
    }

    @Test
    public void mifareUidBccIsChecked() {
        byte[][] pages = new byte[3][4];
        pages[0] = new byte[]{0x04, (byte) 0xA0, 0x10, 0x3C};
        pages[1] = new byte[]{0x11, 0x22, 0x33, 0x44};
        pages[2] = new byte[]{0x44, 0x48, (byte) 0xE0, 0x00};
        String joined = join(AtlasCatalog.decodeMifareUid(pages));
        assertTrue(joined.contains("UID (NXP 7-byte): 04:A0:10:11:22:33:44"));
        assertTrue(joined.contains("BCC0=3C OK"));
        assertTrue(joined.contains("BCC1=44 OK"));
    }

    @Test
    public void persoMappingIsRecovered() {
        assertEquals("zone_a", AtlasCatalog.zonesFromProductName("10 trips, All modes A"));
        assertEquals("all_modes", AtlasCatalog.categoryFromProductName("10 trips, All modes A"));
        assertEquals("1", AtlasCatalog.persoFor("zone_a", "all_modes"));
        assertEquals("5", AtlasCatalog.persoFor("zone_a_b", "bus"));
        assertEquals("4", AtlasCatalog.persoFor("zone_a_b_c_d", "bus"));
        assertEquals("6", AtlasCatalog.persoFor("zone_d", "all_modes"));
        assertEquals("zone_a_b", AtlasCatalog.zonesFromProductName("ZoneAB 1trip"));
        assertEquals(20, AtlasCatalog.persoProfiles().length);
    }

    @Test
    public void apduDecoderNamesSvGet() {
        String text = AtlasCatalog.describeApdu(new byte[]{
                0x00, 0x7C, 0x00, 0x09, 0x1E});
        assertTrue(text.contains("SV GET"));
        assertTrue(text.contains("key=debit"));
        assertTrue(text.contains("v1"));
    }

    @Test
    public void fileCatalogKnowsAppFiles() {
        assertNotNull(AtlasCatalog.findFid(0x2001));
        assertNotNull(AtlasCatalog.findFid(0x2010));
        assertNotNull(AtlasCatalog.findFid(0x2020));
        assertNotNull(AtlasCatalog.findFid(0x202D));
        assertNotNull(AtlasCatalog.findFid(0x3C1D));
        assertTrue(AtlasCatalog.findFid(0x3C1D).appReads);
        assertTrue(AtlasCatalog.findFid(0x2001).appReads);
        assertTrue(AtlasCatalog.describeSfi(0x4D).contains("contract"));
        assertTrue(AtlasCatalog.describeSfi(0x07).contains("read-rule"));
        assertEquals("SV debit key (OID 0x86, object ID 0x30)",
                AtlasCatalog.describeOid(0x86));
        assertEquals("success", AtlasCatalog.swName(0x9000));
        assertEquals("conditions of use not satisfied", AtlasCatalog.swName(0x6985));
    }

    private static String join(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) sb.append(line).append('\n');
        return sb.toString();
    }
}
