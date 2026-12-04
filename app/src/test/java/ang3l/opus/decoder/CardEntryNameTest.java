package ang3l.opus.decoder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Card display names are independent of the products inside the card. */
public class CardEntryNameTest {

    private static CardDatabase.CardEntry entry(String type, String uid,
                                                String label, String product) {
        CardDatabase.CardEntry entry = new CardDatabase.CardEntry();
        entry.cardType = type;
        entry.uid = uid;
        entry.label = label;
        entry.productName = product;
        return entry;
    }

    @Test
    public void userLabelWins() {
        assertEquals("My card", entry("OPUS", "OPUS:04A1B2C3", "My card", "STM Monthly")
                .getDisplayName());
    }

    @Test
    public void productNameIsNotUsedAsCardName() {
        assertEquals("OPUS card 04A1B2C3",
                entry("OPUS", "OPUS:04A1B2C3", null, "STM Monthly").getDisplayName());
    }

    @Test
    public void defaultNameWithoutSerial() {
        assertEquals("OPUS card", entry("OPUS", null, null, "STM Monthly").getDisplayName());
        assertEquals("Occasional card",
                entry("OCCASIONNELLE", "", null, "1 trip").getDisplayName());
    }
}
