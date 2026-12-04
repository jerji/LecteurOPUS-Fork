package ang3l.opus.decoder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** RTL operator files have no per-bus logo; keep the operator logo. */
public class TripLogoTest {

    @Test
    public void busWithoutLogoKeepsOperatorLogo() {
        assertEquals("rtl", Trip.pickLogo("rtl", null));
        assertEquals("rtl", Trip.pickLogo("rtl", ""));
        assertEquals("stm", Trip.pickLogo("stm", null));
    }

    @Test
    public void busLogoWinsWhenPresent() {
        assertEquals("stm_local", Trip.pickLogo("stm", "stm_local"));
    }

    @Test
    public void missingOperatorLogoIsNullSafe() {
        assertNull(Trip.pickLogo(null, null));
        assertNull(Trip.pickLogo(null, ""));
    }
}
