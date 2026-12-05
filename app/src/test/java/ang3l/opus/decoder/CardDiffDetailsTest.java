package ang3l.opus.decoder;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertTrue;

/** Itemized diagnostic diff view. */
public class CardDiffDetailsTest {

    private static Card card() {
        return MifareTestData.card(
                MifareTestData.fixture("fixture-mifare-10-1trip.xml"));
    }

    @Test
    public void listsChangedDiagnosticsWithBeforeAndAfter() {
        Card older = card();
        Card newer = card();
        older.addExtraData("_found_files", "2001".getBytes(StandardCharsets.UTF_8));
        newer.addExtraData("_found_files", "2001,202A".getBytes(StandardCharsets.UTF_8));
        newer.addExtraData("enum_202A_rec1", new byte[]{1, 2, 3});

        String details = CardDiffDetails.build(older, newer);
        assertTrue(details, details.contains("2 fields changed"));
        assertTrue(details, details.contains("[_found_files]"));
        assertTrue(details, details.contains("before: 2001"));
        assertTrue(details, details.contains("after : 2001,202A"));
        assertTrue(details, details.contains("[enum_202A_rec1]"));
        assertTrue(details, details.contains("010203"));
        assertTrue(details, details.contains("(3 bytes)"));
    }

    @Test
    public void absentValuesAreShown() {
        Card older = card();
        Card newer = card();
        older.addExtraData("_fci_2001", new byte[]{8});

        String details = CardDiffDetails.build(older, newer);
        assertTrue(details, details.contains("[_fci_2001]"));
        assertTrue(details, details.contains("before: 08"));
        assertTrue(details, details.contains("after : (absent)"));
    }
}
