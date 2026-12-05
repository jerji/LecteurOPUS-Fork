package ang3l.opus.decoder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Key spelling used by raw deep-scan extras on export/import. */
public class AtlasRawKeysTest {

    @Test
    public void rawKeysKeepTheirSpelling() {
        String[] raw = {
                "sfi_07_rec1", "contract_2020_rec1", "enum_2001",
                "enum_2001_rec1", "enum_sfi_07", "f2001", "_fci_2001"
        };
        for (String key : raw) {
            assertTrue(key, AtlasRawKeys.isRawKey(key));
            assertEquals(key, key, AtlasRawKeys.importKey(key));
        }
    }

    @Test
    public void ordinaryKeysGetUnderscore() {
        assertEquals("_enum_summary", AtlasRawKeys.importKey("enum_summary"));
        assertEquals("_enum_report", AtlasRawKeys.importKey("enum_report"));
        assertEquals("_apdu_log", AtlasRawKeys.importKey("apdu_log"));
        assertEquals("_enum_summary", AtlasRawKeys.importKey("_enum_summary"));
        assertEquals("_fci_2001", AtlasRawKeys.importKey("fci_2001"));
    }

    @Test
    public void textLinesVersusBinaryRecords() {
        assertTrue(AtlasRawKeys.isTextKey("enum_2001"));
        assertTrue(AtlasRawKeys.isTextKey("enum_sfi_07"));
        assertFalse(AtlasRawKeys.isTextKey("enum_2001_rec1"));
        assertFalse(AtlasRawKeys.isTextKey("f2001"));
    }

    @Test
    public void summariesAreNotRawKeys() {
        assertFalse(AtlasRawKeys.isRawKey("enum_summary"));
        assertFalse(AtlasRawKeys.isRawKey("enum_report"));
        assertFalse(AtlasRawKeys.isRawKey("enum_mode"));
        assertFalse(AtlasRawKeys.isRawKey("enum_probes"));
        assertFalse(AtlasRawKeys.isRawKey("apdu_log"));
        assertFalse(AtlasRawKeys.isRawKey("sfi"));
    }
}
