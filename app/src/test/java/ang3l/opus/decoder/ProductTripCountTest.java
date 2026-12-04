package ang3l.opus.decoder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Product-title trip-count parsing for MIFARE full-card counts. */
public class ProductTripCountTest {

    @Test
    public void tripTitlesParseTheLeadingCount() {
        assertEquals(6, Contract.productTripCountForTitle("RTL-OPUS-6 TICK.REG."));
        assertEquals(4, Contract.productTripCountForTitle("4 billets PROMO"));
        assertEquals(2, Contract.productTripCountForTitle("2 free bill 150"));
        assertEquals(2, Contract.productTripCountForTitle("ZoneA 2trips*"));
        assertEquals(2, Contract.productTripCountForTitle("STM-2 trips-OC"));
        assertEquals(10, Contract.productTripCountForTitle("10 trips, All modes A"));
        assertEquals(1, Contract.productTripCountForTitle("regular ticket"));
        assertEquals(1, Contract.productTripCountForTitle("STL-1-TRIP-REG"));
    }

    @Test
    public void timeBasedTitlesReturnZero() {
        assertEquals(0, Contract.productTripCountForTitle("STM-3 consec. days"));
        assertEquals(0, Contract.productTripCountForTitle("STM-1 day"));
        assertEquals(0, Contract.productTripCountForTitle("One day pass"));
        assertEquals(0, Contract.productTripCountForTitle("Monthly, All modes A"));
        assertEquals(0, Contract.productTripCountForTitle("STM-Unlimit. evening"));
        assertEquals(0, Contract.productTripCountForTitle("4 months, All modes A. R"));
    }

    @Test
    public void unknownOrNullTitleReturnsMinusOne() {
        assertEquals(-1, Contract.productTripCountForTitle(null));
        assertEquals(-1, Contract.productTripCountForTitle("mystery fare"));
    }
}
