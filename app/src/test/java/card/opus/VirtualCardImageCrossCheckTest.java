package card.opus;

import org.junit.Assume;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Host-side cross-check for the real HCE virtual-card image captured on
 * 2026-12-04.
 *
 * <p>The test reads the already-decoded on-NVM image
 * {@code work/release/device-h7/2026-12-04/kamelu_virtual.dec.bin} when it is
 * present.  The image is sensitive and gitignored; when it is absent the
 * whole class is skipped with JUnit {@link Assume}.  No phone, adb, Frida or
 * network is used and no key bytes are printed.
 *
 * <p>It exercises the same pure-Java decoders used by the app
 * ({@link AtlasFiles}, {@link AtlasContract}, {@link AtlasSv},
 * {@link AtlasTrip}, {@link AtlasCatalog}) and compares the tree with
 * {@code tools/card_image.py --on-nvm} and with the C host-harness reads
 * recorded in {@code work/release/device-h7/2026-12-04/README.md}.
 */
public class VirtualCardImageCrossCheckTest {

    private static final String IMAGE_REL =
            "work/release/device-h7/2026-12-04/kamelu_virtual.dec.bin";
    private static final String RAW_REL =
            "work/release/device-h7/2026-12-04/kamelu_virtual.bin";
    private static final String CARD_IMAGE_TOOL = "tools/card_image.py";

    private static final int IMAGE_SIZE = 0x10800;
    private static final int FS_START = 0x0A00;
    private static final int FABKEY = 0x980;

    private static final String EXPECTED_SERIAL = "30510088F09D2C06";
    private static final int EXPECTED_SVT_NUM = 0;
    private static final int EXPECTED_BALANCE = 0;

    private static final int SV_KEY_OID = 0x8630;
    private static final int SV_KEY_KVC = 0x21;
    private static final int SV_KEY_KIF = 0x30;
    private static final int SV_KEY_TDES = 1;
    private static final String SV_KEY_DIV = "9F4E9B";

    /**
     * Tree as reported by {@code tools/card_image.py --on-nvm} on the capture.
     * Each row is {OID, object type, SFI, size, descriptor}.
     */
    private static final int[][] EXPECTED_TREE = {
            {0x3F00, 0x22, 0x05, 62976, 0x38},
            {0x0002, 0x21, 0x15, 29, 0x02},
            {0x0003, 0x21, 0x1D, 29, 0x02},
            {0x3F04, 0x21, 0x25, 16, 0x02},
            {0x2000, 0x22, 0x05, 0, 0x38},
            {0x0502, 0x58, 0x05, 8, 0x01},
            {0x8630, 0x51, 0x05, 35, 0x05},
            {0x2004, 0x21, 0x25, 16, 0x02},
            {0x2002, 0x21, 0x15, 29, 0x02},
            {0x2003, 0x21, 0x1D, 29, 0x02},
            {0x2001, 0x21, 0x3D, 58, 0x02},
            {0x2010, 0x21, 0x45, 87, 0x06},
            {0x2040, 0x21, 0xED, 116, 0x02},
            {0x2050, 0x21, 0xF5, 29, 0x02},
            {0x2020, 0x21, 0x4D, 232, 0x02},
            {0x2069, 0x21, 0xCD, 29, 0x06},
            {0x2030, 0x21, 0x8D, 116, 0x02},
    };

    // ---- tree, FabKey and key metadata --------------------------------

    @Test
    public void treeSerialAndSvKeyMetadataMatchPythonMetadata() throws IOException {
        Image image = loadImage();

        assertEquals("FabKey serial", EXPECTED_SERIAL,
                hex(image.data, FABKEY + 0x60, 8));
        assertEquals("FabKey SVTNum", EXPECTED_SVT_NUM,
                u16le(image.data, FABKEY + 0x6C));
        assertEquals("FabKey balance", EXPECTED_BALANCE,
                (int) bigEndian(image.data, FABKEY + 0x6E, 3));

        assertEquals("object count", EXPECTED_TREE.length, image.objects.size());
        for (int i = 0; i < EXPECTED_TREE.length; i++) {
            int[] expected = EXPECTED_TREE[i];
            Obj obj = image.objects.get(i);
            String where = String.format(Locale.US, "object %d (OID 0x%04X)",
                    i, expected[0]);
            assertEquals(where + " OID", expected[0], obj.oid);
            assertEquals(where + " type", expected[1], obj.type);
            assertEquals(where + " SFI", expected[2], obj.sfi);
            assertEquals(where + " size", expected[3], obj.size);
            assertEquals(where + " descriptor", expected[4], obj.descr);
            assertNotNull(where + " known to AtlasCatalog", AtlasCatalog.findFid(obj.oid));
            assertEquals(where + " AtlasCatalog FID", obj.oid,
                    AtlasCatalog.findFid(obj.oid).fid);
            assertEquals(where + " AtlasCatalog SFI", obj.sfi,
                    AtlasCatalog.findFid(obj.oid).sfi);
        }

        // The C host harness read rule uses the Transit AID; the image stores
        // the MF and OPUS/Transit AIDs in the two 16-byte security EFs.
        assertTrue("EF 0x3F04 MF AID prefix",
                hex(image.objects.get(3).body, 0, 10)
                        .startsWith("A000000291D124040090"));
        assertTrue("EF 0x2004 Transit AID prefix",
                hex(image.objects.get(7).body, 0, 10)
                        .startsWith("A000000291D124040091"));

        // SV key object metadata only: never print or assert on key bytes.
        Obj svKey = image.byOid.get(SV_KEY_OID);
        assertNotNull("SV key object 0x8630", svKey);
        assertEquals(0x51, svKey.type);
        assertEquals(35, svKey.size);
        assertEquals("SV key KVC", SV_KEY_KVC, svKey.body[0x10] & 0xFF);
        assertEquals("SV key KIF", SV_KEY_KIF, svKey.body[0x11] & 0xFF);
        assertEquals("SV key TDES flag", SV_KEY_TDES, svKey.body[0x12] & 0xFF);
        assertEquals("SV key diversification", SV_KEY_DIV,
                hex(svKey.body, 0x13, 3));

        // The HCE image has no Calypso SV DF, so the C harness's SVGET v1
        // returns 6D00 and there are no 0x14/0x15 log EFs.
        assertNull("no Calypso DF 0x3F02", image.byOid.get(0x3F02));
        assertNull("no SV reload log EF 0x14", image.byOid.get(0x14));
        assertNull("no SV debit log EF 0x15", image.byOid.get(0x15));
        for (int oid = 0x202A; oid <= 0x202D; oid++) {
            assertNull(String.format(Locale.US, "no ticket EF 0x%04X", oid),
                    image.byOid.get(oid));
        }

        System.out.println("VIRTUAL image: serial=" + EXPECTED_SERIAL
                + " SVTNum=" + EXPECTED_SVT_NUM + " balance=" + EXPECTED_BALANCE
                + " objects=" + image.objects.size());
        System.out.println(String.format(Locale.US,
                "VIRTUAL SV key 0x%04X: KVC=0x%02X KIF=0x%02X TDES=%d div=%s "
                        + "record=%d bytes (key bytes not printed)",
                SV_KEY_OID, SV_KEY_KVC, SV_KEY_KIF, SV_KEY_TDES, SV_KEY_DIV,
                svKey.size));
        System.out.println("VIRTUAL image has no DF 0x3F02, no EF 0x14/0x15 "
                + "and no ticket EFs 0x202A..0x202D");
    }

    // ---- records through the Java decoders ----------------------------

    @Test
    public void environmentContractAndTripRecordsDecode() throws IOException {
        Image image = loadImage();

        // The C host harness read EF 0x2001 record 1 as
        // 047892000B17D8CA830B33EC6480... ; the image body must start with it.
        byte[] environmentBody = requireBody(image, 0x2001);
        assertEquals("C host READ 2001 r1 prefix",
                "047892000B17D8CA830B33EC6480", hex(environmentBody, 0, 14));

        AtlasFiles.Environment env = AtlasFiles.decodeEnvironment(environmentBody);
        assertFalse("environment empty", env.empty);
        assertFalse("environment truncated", env.truncated);
        assertEquals("environment version", Integer.valueOf(1), env.version);
        assertEquals("environment network BCD", "1196033", env.networkIdBcd());
        assertEquals("environment issuer", Integer.valueOf(98),
                env.applicationIssuerId);
        assertEquals("environment validity end days", Integer.valueOf(16070),
                env.validityEndDays);
        assertEquals("environment data bitmap", Integer.valueOf(5),
                env.dataBitmap);
        assertEquals("environment holder general bitmap", Integer.valueOf(0x16),
                env.holderGeneralBitmap);
        assertEquals("environment holder birth bitmap", Integer.valueOf(1),
                env.holderBirthBitmap);
        assertEquals("environment holder profiles count", Integer.valueOf(0),
                env.holderProfilesCount);
        assertEquals("environment holder profile slots", 4,
                env.holderProfiles.size());
        for (AtlasFiles.HolderProfile profile : env.holderProfiles) {
            assertFalse("empty holder profile is not present", profile.present());
        }

        // EF 0x2020 is 8 x 29-byte contract/subscription records.  Only
        // record 1 is populated in this virtual card.
        byte[] subscriptionBody = requireBody(image, 0x2020);
        assertEquals("EF 0x2020 record count", 8, subscriptionBody.length / 29);
        AtlasContract.Fields contract = AtlasContract.decode(
                Arrays.copyOfRange(subscriptionBody, 0, 29), new byte[0]);
        assertFalse("contract empty", contract.empty);
        assertFalse("contract truncated", contract.truncated);
        assertEquals("contract bitmap", 0x0F, contract.contractBitmap);
        assertEquals("contract provider", Integer.valueOf(1), contract.provider);
        assertEquals("contract tariff", Integer.valueOf(0x0B45),
                contract.tariff);
        assertEquals("contract validity bitmap", Integer.valueOf(3),
                contract.validityBitmap);
        assertEquals("contract validity start days", Integer.valueOf(0),
                contract.startDays);
        assertEquals("contract validity end days", Integer.valueOf(0),
                contract.endDays);
        assertTrue("contract details present", contract.detailsPresent);
        assertEquals("contract data bitmap", Integer.valueOf(0x1FD),
                contract.contractDataBitmap);
        assertEquals("contract sale date days", Integer.valueOf(10929),
                contract.saleDateDays);
        assertEquals("contract sale time minutes", Integer.valueOf(78),
                contract.saleTimeMinutes);
        assertEquals("contract sale agent", Integer.valueOf(32),
                contract.saleAgent);
        assertEquals("contract status", Integer.valueOf(0), contract.status);
        assertEquals("contract used flag", Integer.valueOf(0), contract.used);
        assertEquals("contract ticket count (no ticket EF)", 0,
                contract.ticketCount);
        assertEquals("contract ticket slot", "", contract.ticketSlotHex);

        for (int record = 1; record < 8; record++) {
            AtlasContract.Fields empty = AtlasContract.decode(
                    Arrays.copyOfRange(subscriptionBody, record * 29,
                            (record + 1) * 29), new byte[0]);
            assertEquals("contract record " + (record + 1) + " bitmap", 0,
                    empty.contractBitmap);
            assertNull("contract record " + (record + 1) + " provider",
                    empty.provider);
        }

        // EF 0x2010 holds three 29-byte OPUS trip records, all zero here.
        byte[] tripsBody = requireBody(image, 0x2010);
        assertEquals("EF 0x2010 record count", 3, tripsBody.length / 29);
        for (int record = 0; record < 3; record++) {
            AtlasTrip.Opus trip = AtlasTrip.decodeOpus(
                    Arrays.copyOfRange(tripsBody, record * 29,
                            (record + 1) * 29));
            assertTrue("trip record " + (record + 1) + " empty", trip.empty);
            assertFalse("trip record " + (record + 1) + " truncated",
                    trip.truncated);
        }

        System.out.println("VIRTUAL environment: version=" + env.version
                + " network=" + env.networkIdBcd()
                + " issuer=" + env.applicationIssuerId
                + " validityEndDays=" + env.validityEndDays
                + " (2040-12-31) holderProfilesCount=" + env.holderProfilesCount);
        System.out.println("VIRTUAL contract r1: bitmap=0x" + contract.contractBitmapHex()
                + " provider=" + contract.provider
                + " tariff=0x" + String.format(Locale.US, "%04X", contract.tariff)
                + " validityBitmap=" + contract.validityBitmap
                + " startDays=" + contract.startDays
                + " endDays=" + contract.endDays
                + " dataBitmap=0x" + contract.contractDataBitmapHex()
                + " saleDateDays=" + contract.saleDateDays
                + " (2026-12-04) saleTime=" + contract.saleTimeMinutes
                + " saleAgent=" + contract.saleAgent
                + " status=" + contract.status + " used=" + contract.used);
        System.out.println("VIRTUAL contracts r2..r8: empty (bitmap 0); "
                + "EF 0x2010 trips r1..r3: empty");
    }

    @Test
    public void logRecordsDecodeWithAtlasSvButImageHasNoSvDf() throws IOException {
        Image image = loadImage();

        byte[] mfLog = requireBody(image, 0x0002);
        byte[] opusLog = requireBody(image, 0x2002);
        assertEquals("MF debit-log EF 0x0002 record size", 29, mfLog.length);
        assertEquals("OPUS debit-log EF 0x2002 record size", 29,
                opusLog.length);
        assertArrayEquals("MF and OPUS copy of the log record", mfLog, opusLog);

        AtlasSv.SvLog debit = AtlasSv.decodeDebitLog(mfLog);
        assertEquals("log decoder kind", "debit", debit.kind);
        assertTrue("log is a full 29-byte record", debit.complete);
        assertFalse("log not truncated", debit.truncated);
        assertEquals(29, debit.expectedLength);
        assertEquals("log amount", 0, debit.amountValue);
        assertEquals("log transaction ref", "0000000000000004",
                debit.transactionRefHex());
        assertEquals("log new balance", 147, debit.newBalanceValue);
        assertEquals("log new balance hex", "000093", debit.newBalanceHex());
        assertEquals("log new SVT number", 48439, debit.newSvtNum);

        assertTrue("EF 0x0003 is all zero",
                allZero(requireBody(image, 0x0003)));
        assertTrue("EF 0x2003 is all zero",
                allZero(requireBody(image, 0x2003)));

        // No Calypso SV DF means SVGet cannot be exercised on this image.
        assertNull(image.byOid.get(0x3F02));
        assertNull(image.byOid.get(0x14));
        assertNull(image.byOid.get(0x15));

        System.out.println("VIRTUAL log EF 0x0002/0x2002 through "
                + "AtlasSv.decodeDebitLog: kind=" + debit.kind
                + " amount=" + debit.amountValue
                + " ref=" + debit.transactionRefHex()
                + " balance=" + debit.newBalanceValue
                + "/" + debit.newBalanceHex()
                + " svt=" + debit.newSvtNum
                + " (no SV DF 0x3F02; SVGet not present in image)");
    }

    // ---- cross-check against tools/card_image.py ----------------------

    @Test
    public void pythonCardImageToolMatchesJavaTree() throws Exception {
        Image image = loadImage();
        File root = repoRoot();
        Assume.assumeTrue("card_image.py not found from "
                + System.getProperty("user.dir"), root != null);
        File raw = new File(root, RAW_REL);
        Assume.assumeTrue("on-NVM raw image not present: " + RAW_REL,
                raw.isFile());

        ProcessBuilder pb = new ProcessBuilder("python3",
                new File(root, CARD_IMAGE_TOOL).getAbsolutePath(),
                raw.getAbsolutePath(), "--on-nvm");
        pb.directory(root);
        pb.redirectErrorStream(true);

        Process process;
        try {
            process = pb.start();
        } catch (IOException e) {
            Assume.assumeNoException("python3 is not available", e);
            return;
        }

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
        }
        assertTrue("python3 card_image.py timed out",
                process.waitFor(60, TimeUnit.SECONDS));
        assertEquals("python3 card_image.py failed:\n" + output, 0,
                process.exitValue());

        String text = output.toString();
        assertTrue("python serial line", text.contains(
                "serial: " + EXPECTED_SERIAL.toLowerCase(Locale.US)));
        assertTrue("python SVTNum/balance line",
                text.contains("SVTNum: 0  balance: 0"));
        assertTrue("python SV key metadata line", text.contains(
                "KVC=0x21 KIF=0x30 TDES=1 div=9f4e9b"));

        Map<Integer, int[]> parsed = new LinkedHashMap<>();
        Matcher matcher = Pattern.compile(
                "oid=([0-9a-f]{4}) sfi=([0-9a-f]{2}) size=\\s*(\\d+)")
                .matcher(text);
        while (matcher.find()) {
            parsed.put(Integer.parseInt(matcher.group(1), 16), new int[]{
                    Integer.parseInt(matcher.group(2), 16),
                    Integer.parseInt(matcher.group(3))});
        }

        assertEquals("python object count", EXPECTED_TREE.length, parsed.size());
        for (int[] expected : EXPECTED_TREE) {
            int[] actual = parsed.get(expected[0]);
            assertNotNull(String.format(Locale.US,
                    "python tree missing OID 0x%04X", expected[0]), actual);
            assertEquals(String.format(Locale.US,
                    "python SFI for OID 0x%04X", expected[0]),
                    expected[2], actual[0]);
            assertEquals(String.format(Locale.US,
                    "python size for OID 0x%04X", expected[0]),
                    expected[3], actual[1]);
        }

        // The Java tree and the Python tool agree on every object and size.
        assertEquals(image.objects.size(), parsed.size());
        for (Obj obj : image.objects) {
            int[] actual = parsed.get(obj.oid);
            assertNotNull("Java OID 0x" + Integer.toHexString(obj.oid)
                    + " missing from Python output", actual);
            assertEquals("SFI for OID 0x" + Integer.toHexString(obj.oid),
                    obj.sfi, actual[0]);
            assertEquals("size for OID 0x" + Integer.toHexString(obj.oid),
                    obj.size, actual[1]);
        }

        System.out.println("VIRTUAL tools/card_image.py --on-nvm agrees with "
                + "the Java tree: " + parsed.size()
                + " objects, serial " + EXPECTED_SERIAL
                + ", SV key KVC/KIF/TDES/div match");
    }

    // ---- helpers ------------------------------------------------------

    private static final class Obj {
        final int addr;
        final int type;
        final int oid;
        final int next;
        final int descr;
        final int sfi;
        final int size;
        final int bodyOffset;
        final byte[] body;

        Obj(int addr, int type, int oid, int next, int descr, int sfi,
            int size, int bodyOffset, byte[] body) {
            this.addr = addr;
            this.type = type;
            this.oid = oid;
            this.next = next;
            this.descr = descr;
            this.sfi = sfi;
            this.size = size;
            this.bodyOffset = bodyOffset;
            this.body = body;
        }
    }

    private static final class Image {
        final byte[] data;
        final List<Obj> objects = new ArrayList<>();
        final Map<Integer, Obj> byOid = new LinkedHashMap<>();

        Image(byte[] data) {
            this.data = data;
        }
    }

    private static Image loadImage() throws IOException {
        File file = repoFile(IMAGE_REL);
        Assume.assumeTrue("virtual-card image not present: " + IMAGE_REL,
                file != null && file.isFile());
        byte[] data = Files.readAllBytes(file.toPath());
        assertEquals("image size", IMAGE_SIZE, data.length);

        Image image = new Image(data);
        Set<Integer> seen = new HashSet<>();
        int addr = FS_START;
        while (addr != 0) {
            assertTrue("object-chain cycle at 0x"
                    + Integer.toHexString(addr), seen.add(addr));
            assertTrue("object address outside image: 0x"
                    + Integer.toHexString(addr),
                    addr >= FS_START && addr + 16 <= data.length);
            int type = u8(data, addr);
            int oid = u16le(data, addr + 5);
            int next = (int) u32le(data, addr + 7);
            int descr = u8(data, addr + 11);
            int sfi = u8(data, addr + 12);
            int size = u16le(data, addr + 13);
            if (type == 0 && oid == 0) break;

            int ext = extendedHeaderLength(type, descr);
            int bodyOffset = addr + 16 + ext;
            byte[] body = null;
            if (type == 0x21 || type == 0x51 || type == 0x58) {
                assertTrue(String.format(Locale.US,
                        "body outside image for OID 0x%04X", oid),
                        bodyOffset >= FS_START && bodyOffset + size <= data.length);
                body = Arrays.copyOfRange(data, bodyOffset, bodyOffset + size);
            }

            Obj obj = new Obj(addr, type, oid, next, descr, sfi, size,
                    bodyOffset, body);
            image.objects.add(obj);
            image.byOid.put(oid, obj);
            assertTrue("too many objects in image", image.objects.size() < 200);
            addr = next;
        }
        assertFalse("no objects found in virtual-card image",
                image.objects.isEmpty());
        return image;
    }

    private static int extendedHeaderLength(int type, int descr) {
        switch (type) {
            case 0x22: // DF / AID
                return 41;
            case 0x21: // EF: fixed / cyclic / variable / transparent
                switch (descr & 0x0F) {
                    case 1: return 18;
                    case 2: return 20;
                    case 4: return 19;
                    case 6: return 21;
                    default: return 0;
                }
            case 0x51: // key object
            case 0x58: // key object
                return 12;
            default:
                return 0;
        }
    }

    private static byte[] requireBody(Image image, int oid) {
        Obj obj = image.byOid.get(oid);
        assertNotNull(String.format(Locale.US, "EF 0x%04X missing", oid), obj);
        assertNotNull(String.format(Locale.US, "EF 0x%04X has no body", oid),
                obj.body);
        return obj.body;
    }

    private static boolean allZero(byte[] data) {
        for (byte value : data) {
            if (value != 0) return false;
        }
        return true;
    }

    private static int u8(byte[] data, int off) {
        return data[off] & 0xFF;
    }

    private static int u16le(byte[] data, int off) {
        return (data[off] & 0xFF) | ((data[off + 1] & 0xFF) << 8);
    }

    private static long u32le(byte[] data, int off) {
        return (data[off] & 0xFFL)
                | ((data[off + 1] & 0xFFL) << 8)
                | ((data[off + 2] & 0xFFL) << 16)
                | ((data[off + 3] & 0xFFL) << 24);
    }

    private static long bigEndian(byte[] data, int off, int length) {
        long value = 0;
        for (int i = 0; i < length; i++) {
            value = (value << 8) | (data[off + i] & 0xFFL);
        }
        return value;
    }

    private static String hex(byte[] data, int off, int length) {
        StringBuilder out = new StringBuilder(length * 2);
        for (int i = 0; i < length; i++) {
            out.append(String.format(Locale.US, "%02X", data[off + i] & 0xFF));
        }
        return out.toString();
    }

    private static File repoRoot() {
        File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
        for (int depth = 0; depth < 10 && dir != null; depth++) {
            if (new File(dir, CARD_IMAGE_TOOL).isFile()) return dir;
            dir = dir.getParentFile();
        }
        return null;
    }

    private static File repoFile(String path) {
        File root = repoRoot();
        if (root == null) return null;
        File file = new File(root, path);
        return file.isFile() ? file : null;
    }
}
