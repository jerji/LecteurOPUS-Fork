package ang3l.opus.decoder;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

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
}
