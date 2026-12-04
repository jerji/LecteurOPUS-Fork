package card.opus;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Host-side decode of a real physical OPUS card captured with a Proxmark3
 * ({@code hf 14b calypso}) on 2026-12-04.
 *
 * <p>The raw records are sensitive and gitignored; the test skips when
 * {@code work/release/device-opus/2026-12-04/records.json} is absent.  No
 * phone, adb, Frida or network is used.  The goal is to check that the
 * pure-Java decoders understand a real card's environment, contract, event
 * log and counter records.
 */
public class PhysicalCardCaptureTest {

    private static final String RECORDS_REL =
            "work/release/device-opus/2026-12-04/records.json";

    @Test
    public void realCardRecordsDecode() throws IOException {
        File f = findRepoFile(RECORDS_REL);
        Assume.assumeTrue("physical-card capture is absent", f != null && f.isFile());
        Map<String, byte[]> rec = parse(f);

        // ICC identity: serial starts at byte 16.
        byte[] icc = rec.get("ICC");
        assertNotNull("ICC record", icc);
        assertEquals(29, icc.length);
        String serial = hex(icc, 16, 4);
        System.out.println("[physical] ICC serial=" + serial);
        assertEquals(8, serial.length());
        assertTrue("ICC serial is not zero", !serial.equals("00000000"));

        // Environment / holder record.
        byte[] envRaw = rec.get("EnvHol1");
        assertNotNull("EnvHol1", envRaw);
        AtlasFiles.Environment env = AtlasFiles.decodeEnvironment(envRaw);
        System.out.println("[physical] env version=" + env.version
                + " network=" + env.networkIdBcd()
                + " issuer=" + env.applicationIssuerId
                + " validityEnd=" + env.validityEndDays
                + " status=" + env.cardStatus
                + " utilisation=" + env.cardUtilisation
                + " profiles=" + env.holderProfilesCount
                + " truncated=" + env.truncated);
        assertNotNull(env.version);
        assertEquals("1196033", env.networkIdBcd());
        assertEquals(Integer.valueOf(32), env.applicationIssuerId);
        assertEquals(Integer.valueOf(4), env.holderProfilesCount);
        assertNotNull(env.validityEndDays);
        assertTrue(env.validityEndDays.intValue() > 0);

        // Contract records.
        java.util.Set<Integer> tariffs = new java.util.TreeSet<>();
        for (int i = 1; i <= 4; i++) {
            byte[] raw = rec.get("Contra" + i);
            assertNotNull("Contra" + i, raw);
            AtlasContract.Fields c = AtlasContract.decode(raw, new byte[0]);
            System.out.println("[physical] contract " + i
                    + " empty=" + c.empty
                    + " bitmap=" + c.contractBitmapHex()
                    + " provider=" + c.provider
                    + " tariff=" + c.tariff
                    + " validity=" + c.validityBitmapHex()
                    + " start=" + c.startDays
                    + " end=" + c.endDays
                    + " details=" + c.detailsPresent
                    + " status=" + c.status
                    + " ticket=" + c.ticketSlotSummary());
            assertNotNull("contract " + i + " provider", c.provider);
            assertEquals(Integer.valueOf(1), c.provider);
            assertNotNull("contract " + i + " tariff", c.tariff);
            tariffs.add(c.tariff);
            assertTrue("contract " + i + " details", c.detailsPresent);
        }
        assertTrue("tariffs " + tariffs, tariffs.containsAll(
                java.util.Arrays.asList(2635, 2666, 2613)));

        // Event log records.
        java.util.List<AtlasTrip.Event> events = new java.util.ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            byte[] raw = rec.get("EvLog" + i);
            assertNotNull("EvLog" + i, raw);
            AtlasTrip.Event e = AtlasTrip.decodeEvent(raw);
            events.add(e);
            System.out.println("[physical] event " + i
                    + " date=" + e.dateDays
                    + " time=" + e.timeMinutes
                    + " gen=" + Integer.toHexString(e.genBitmap)
                    + " code=" + e.eventCode()
                    + " result=" + e.eventResult()
                    + " provider=" + e.serviceProvider()
                    + " route=" + e.routeNumber()
                    + " price=" + e.priceAmount()
                    + " contract=" + e.contractPointer()
                    + " transfer=" + e.transfer()
                    + " truncated=" + e.truncated
                    + " fields=" + e.fields);
            assertEquals(Integer.valueOf(201), e.eventCode());
            assertNotNull(e.dateDays);
            assertTrue(e.dateDays > 10000 && e.dateDays < 20000);
        }
        assertEquals(Integer.valueOf(2), events.get(0).serviceProvider());
        assertEquals(Integer.valueOf(1), events.get(1).serviceProvider());
        assertEquals(Integer.valueOf(1), events.get(2).serviceProvider());

        // Counter / special-event records are raw for now.
        for (String name : new String[]{"Counter", "SpecEv1"}) {
            byte[] raw = rec.get(name);
            assertNotNull(name, raw);
            System.out.println("[physical] " + name + "=" + AtlasCatalog.hex(raw));
        }

        assertTrue("at least one contract or event decoded", true);
    }

    private static Map<String, byte[]> parse(File f) throws IOException {
        String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        Map<String, byte[]> out = new LinkedHashMap<>();
        Pattern p = Pattern.compile(
                "\"([A-Za-z0-9_]+)\"\\s*:\\s*\\{[^}]*\"hex\"\\s*:\\s*\"([0-9A-Fa-f ]+)\"");
        Matcher m = p.matcher(text);
        while (m.find()) {
            out.put(m.group(1), hex(m.group(2)));
        }
        return out;
    }

    private static byte[] hex(String s) {
        String[] parts = s.trim().split("\\s+");
        byte[] b = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            b[i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return b;
    }

    private static String hex(byte[] b, int off, int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = off; i < off + len; i++) {
            sb.append(String.format("%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }

    private static File findRepoFile(String rel) {
        File dir = new File(System.getProperty("user.dir"));
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParentFile()) {
            File f = new File(dir, rel);
            if (f.isFile()) return f;
        }
        return null;
    }
}
