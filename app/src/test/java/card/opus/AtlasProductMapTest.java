package card.opus;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * G3/G4 plain-JVM checks for the operator-aware product map and the ARTM
 * zone/type/price fallback.
 *
 * <p>The product pairs come from a private real-card export that is not
 * retained in this repository. The ARTM data comes from
 * {@code work/release/artm-open-data/titres.json}. No phone, Frida or card was
 * used.
 */
public class AtlasProductMapTest {

    private static final String SAMPLE_ARTM = "{\"current\":{"
            + "\"1\":{\"id\":1,\"name\":\"TRAM1-Mensuel-O\",\"support\":"
            + "\"Carte à puce commune de transport\",\"type\":\"Mensuel\","
            + "\"category\":\"Tarif ordinaire\",\"zone\":\"TRAM1\",\"price\":104.0},"
            + "\"1673\":{\"id\":1673,\"name\":\"Zone A 10passages-O\",\"support\":"
            + "\"Carte à puce commune de transport\",\"type\":\"Multi-passages\","
            + "\"category\":\"Tarif ordinaire\",\"zone\":\"A\",\"price\":35.0},"
            + "\"1666\":{\"id\":1666,\"name\":\"Zone A 1passage-O\",\"support\":"
            + "\"Carte magnétique jetable\",\"type\":\"Billet unitaire\","
            + "\"category\":\"Tarif ordinaire\",\"zone\":\"A\",\"price\":3.75},"
            + "\"1736\":{\"id\":1736,\"name\":\"Zone A-1 passages-O\",\"support\":"
            + "\"Carte magnétique jetable\",\"type\":\"Billet unitaire\","
            + "\"category\":\"Tarif ordinaire\",\"zone\":\"A\",\"price\":3.75}"
            + "}}";

    @Test
    public void productCodesXmlHasConfirmedRealPairs() throws IOException {
        AtlasProductMap map = AtlasProductMap.parseXml(read(productCodesXml()));

        AtlasProductMap.Lookup tenTrips = map.lookup(1, 0x0A4B);
        assertEquals(AtlasProductMap.Source.OPERATOR, tenTrips.source);
        assertEquals("10 trips, All modes A", tenTrips.name);
        assertEquals(1, tenTrips.operatorId);

        AtlasProductMap.Lookup oneBus = map.lookup(1, 0x0A6A);
        assertEquals(AtlasProductMap.Source.OPERATOR, oneBus.source);
        assertEquals("1 trip, Bus", oneBus.name);

        AtlasProductMap.Lookup monthly = map.lookup(1, 0x0A35);
        assertEquals(AtlasProductMap.Source.OPERATOR, monthly.source);
        assertEquals("Monthly, All modes A", monthly.name);

        AtlasProductMap.Lookup zoneAb = map.lookup(4, 0x3294);
        assertEquals(AtlasProductMap.Source.OPERATOR, zoneAb.source);
        assertEquals("ZoneAB 1trip", zoneAb.name);
        assertEquals(4, zoneAb.operatorId);
    }

    @Test
    public void confirmedOpusPairsAreOperatorScopedWithLegacyFallback() throws IOException {
        AtlasProductMap map = AtlasProductMap.parseXml(read(productCodesXml()));
        // The evidence is ContractProvider 1 for 0A4B; it must not be silently
        // claimed as a global mapping for every operator.  The operator entry
        // wins, and a documented global fallback keeps older callers working.
        AtlasProductMap.Lookup scoped = map.lookup(1, 0x0A4B);
        assertEquals(AtlasProductMap.Source.OPERATOR, scoped.source);
        assertEquals("10 trips, All modes A", scoped.name);
        AtlasProductMap.Lookup legacy = map.lookup(4, 0x0A4B);
        assertEquals(AtlasProductMap.Source.GLOBAL, legacy.source);
        assertEquals("10 trips, All modes A", legacy.name);
        // 3294 is strictly a MIFARE page-5 operator 4 product: no global entry.
        assertEquals(AtlasProductMap.Source.UNKNOWN, map.lookup(0, 0x3294).source);
        assertEquals(AtlasProductMap.Source.UNKNOWN, map.lookup(1, 0x3294).source);
    }

    @Test
    public void explicitUnmappedCodesNeverGetAName() throws IOException {
        AtlasProductMap map = AtlasProductMap.parseXml(read(productCodesXml()));

        // 3293 is a real MIFARE code, but no title source names it.
        AtlasProductMap.Lookup three293 = map.lookup(4, 0x3293);
        assertEquals(AtlasProductMap.Source.UNKNOWN, three293.source);
        assertNull(three293.name);
        assertTrue(three293.detail.contains("explicitly unmapped"));
        assertTrue(three293.detail.contains("3293"));

        assertEquals(1, map.unmappedCount());
    }

    @Test
    public void capturedServerCatalogCoversPreviouslyUnmappedOpusCode() throws IOException {
        AtlasProductMap map = AtlasProductMap.parseXml(read(productCodesXml()));

        // G6: the captured Chrono catalog maps 0A2C (contractCode 2604).
        AtlasProductMap.Lookup zeroA2C = map.lookup(1, 0x0A2C);
        assertEquals(AtlasProductMap.Source.GLOBAL, zeroA2C.source);
        assertEquals("Zone A-Subscr.-O", zeroA2C.name);

        // A spot check from the generated catalog.
        assertEquals("Privilege fees", map.lookup(1, 0x0001).name);
        assertTrue(map.mappedCount() >= 2200);
    }

    @Test
    public void operatorScopedEntryWinsOverGlobalFallback() {
        AtlasProductMap map = AtlasProductMap.parseXml(
                "<products>"
                        + "<product code=\"1234\" operator=\"8\" name=\"STM local\"/>"
                        + "<product code=\"1234\" name=\"Global fallback\"/>"
                        + "</products>");
        AtlasProductMap.Lookup local = map.lookup(8, 0x1234);
        assertEquals(AtlasProductMap.Source.OPERATOR, local.source);
        assertEquals("STM local", local.name);
        AtlasProductMap.Lookup other = map.lookup(20, 0x1234);
        assertEquals(AtlasProductMap.Source.GLOBAL, other.source);
        assertEquals("Global fallback", other.name);
        AtlasProductMap.Lookup globalDirect = map.lookup(0, 0x1234);
        assertEquals(AtlasProductMap.Source.GLOBAL, globalDirect.source);
        assertEquals("Global fallback", globalDirect.name);
    }

    @Test
    public void unknownCodeReportsRawCodeAndOperator() {
        AtlasProductMap map = AtlasProductMap.empty();
        AtlasProductMap.Lookup lookup = map.lookup(42, 0xBEEF);
        assertEquals(AtlasProductMap.Source.UNKNOWN, lookup.source);
        assertNull(lookup.name);
        assertEquals(42, lookup.operatorId);
        assertEquals("BEEF", lookup.codeHex());
        assertTrue(lookup.summary().contains("source=unknown"));
        assertTrue(lookup.summary().contains("code=0xBEEF"));
        assertTrue(lookup.summary().contains("operator=42"));
        assertTrue(lookup.summary().contains("name=UNKNOWN"));
    }

    @Test
    public void artmFallbackMatchesHintsButDoesNotClaimProductCode() {
        AtlasArtmCatalog catalog = AtlasArtmCatalog.parse(SAMPLE_ARTM);
        AtlasProductMap map = new AtlasProductMap.Builder()
                .artm(catalog)
                .build();

        // No hints: the private product code is not guessed to be a TitreId.
        AtlasProductMap.Lookup codeOnly = map.lookup(1, 0x9999);
        assertEquals(AtlasProductMap.Source.UNKNOWN, codeOnly.source);
        assertNull(codeOnly.artmTitreId);

        // Unique zone/type/price: return the official title, tagged ARTM.
        AtlasProductMap.Lookup match = map.lookup(1, 0x9999,
                "zone_a", "Multi-passages", 35.0);
        assertEquals(AtlasProductMap.Source.ARTM, match.source);
        assertEquals(Integer.valueOf(1673), match.artmTitreId);
        assertEquals("Zone A 10passages-O", match.name);
        assertTrue(match.detail.contains("not a product-code claim"));

        // Two titles share A / Billet unitaire / 3.75: remain unknown.
        AtlasProductMap.Lookup ambiguous = map.lookup(1, 0x9999,
                "A", "Billet unitaire", 3.75);
        assertEquals(AtlasProductMap.Source.UNKNOWN, ambiguous.source);
        assertNull(ambiguous.name);
        assertEquals(2, ambiguous.artmCandidateCount);
        assertTrue(ambiguous.detail.contains("ambiguous"));
    }

    @Test
    public void artmCatalogReadsRealTitresJson() throws IOException {
        File file = repoFile("work/release/artm-open-data/titres.json");
        Assume.assumeTrue("titres.json not present", file != null);
        AtlasArtmCatalog catalog = AtlasArtmCatalog.parse(read(file));
        assertEquals(1095, catalog.size());
        assertNotNull(catalog.byId(1673));
        assertEquals("Zone A 10passages-O", catalog.byId(1673).name);
        List<AtlasArtmCatalog.Title> matches =
                catalog.matchAll("A", "Multi-passages", 35.0);
        assertEquals(1, matches.size());
    }

    @Test
    public void bundledArtmAssetParses() throws IOException {
        File file = repoFile(
                "work/release/lecteur-opus/LecteurOPUS-Fork/app/src/main/assets/artm_titres.json");
        Assume.assumeTrue("bundled ARTM asset not present", file != null);
        AtlasArtmCatalog catalog = AtlasArtmCatalog.parse(read(file));
        assertEquals(1095, catalog.size());
        assertNotNull(catalog.byId(1673));
        assertEquals("Zone A 10passages-O", catalog.byId(1673).name);
    }

    private static File productCodesXml() {
        File file = repoFile(
                "work/release/lecteur-opus/LecteurOPUS-Fork/app/src/main/res/xml/product_codes.xml");
        assertNotNull("product_codes.xml not found from "
                + System.getProperty("user.dir"), file);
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
