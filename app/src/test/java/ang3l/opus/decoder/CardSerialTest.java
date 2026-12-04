package ang3l.opus.decoder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Serial normalization used to group scans of the same physical card. */
public class CardSerialTest {

    @Test
    public void serialIsTypePrefixedAndUppercase() {
        assertEquals("OPUS:04A1B2C3", CardDatabase.serialFor(
                "OPUS", new byte[]{0x04, (byte) 0xA1, (byte) 0xB2, (byte) 0xC3}));
    }

    @Test
    public void emptyOrNullUidIsEmpty() {
        assertEquals("", CardDatabase.serialFor("OPUS", new byte[0]));
        assertEquals("", CardDatabase.serialFor("OPUS", null));
    }

    @Test
    public void missingTypeFallsBackToCard() {
        assertEquals("CARD:0102", CardDatabase.serialFor(null, new byte[]{1, 2}));
    }
}
