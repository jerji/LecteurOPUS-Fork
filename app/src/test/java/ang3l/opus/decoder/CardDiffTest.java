package ang3l.opus.decoder;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Baseline behavior of the semantic scan diff. */
public class CardDiffTest {

    private static Card card() {
        Card card = MifareTestData.card(
                MifareTestData.fixture("fixture-mifare-10-1trip.xml"));
        assertNotNull(card);
        return card;
    }

    @Test
    public void firstScan() {
        assertEquals(Collections.singletonList("First scan"),
                CardDiff.between(null, card()));
    }

    @Test
    public void identicalScansHaveNoChanges() {
        Card card = card();
        assertEquals(Collections.singletonList("No change"),
                CardDiff.between(card, card));
    }

    @Test
    public void nullNewerIsSafe() {
        assertEquals(Collections.singletonList("No card data"),
                CardDiff.between(null, null));
    }

    @Test
    public void diagnosticExtrasAreDiffed() {
        Card older = card();
        Card newer = card();
        older.addExtraData("_found_files", "1234,5678".getBytes(StandardCharsets.UTF_8));
        newer.addExtraData("_found_files", "1234,9999".getBytes(StandardCharsets.UTF_8));
        newer.addExtraData("_sv_get_sw", "9000".getBytes(StandardCharsets.UTF_8));

        List<String> changes = CardDiff.between(older, newer);
        String text = changes.toString();
        assertTrue(text, text.contains("Deep scan files"));
        assertTrue(text, text.contains("Stored-value status changed"));
    }
}
