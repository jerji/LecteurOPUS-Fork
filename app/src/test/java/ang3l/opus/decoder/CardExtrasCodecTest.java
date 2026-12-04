package ang3l.opus.decoder;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Ensures the deep-enumeration/diagnostic extras survive a DB round-trip. */
public class CardExtrasCodecTest {

    @Test
    public void textAndBinaryExtrasRoundTrip() {
        Map<String, byte[]> extras = new HashMap<>();
        extras.put("_enum_summary", "probes=412; completed"
                .getBytes(StandardCharsets.UTF_8));
        extras.put("_enum_report", "0x2001 SFI 0x3D\nrec 1 [29] SW 9000\n"
                .getBytes(StandardCharsets.UTF_8));
        extras.put("_found_files", "2001,2010,2020".getBytes(StandardCharsets.UTF_8));
        extras.put("_uid", new byte[]{0x04, (byte) 0xDF, 0x13});
        extras.put("enum_2001_rec1", new byte[]{0, 1, 2, (byte) 0xFF});

        Map<String, byte[]> decoded = CardExtrasCodec.decode(
                CardExtrasCodec.encode(extras));
        assertEquals(extras.size(), decoded.size());
        for (Map.Entry<String, byte[]> entry : extras.entrySet()) {
            assertArrayEquals(entry.getValue(), decoded.get(entry.getKey()));
        }
    }

    @Test
    public void nullValuesAndCorruptBlobsAreSafe() {
        Map<String, byte[]> extras = new HashMap<>();
        extras.put("_empty", new byte[0]);
        extras.put("_null", null);
        Map<String, byte[]> decoded = CardExtrasCodec.decode(
                CardExtrasCodec.encode(extras));
        assertEquals(2, decoded.size());
        assertTrue(decoded.containsKey("_null"));
        assertArrayEquals(new byte[0], decoded.get("_empty"));

        assertTrue(CardExtrasCodec.decode(null).isEmpty());
        assertTrue(CardExtrasCodec.decode(new byte[]{1, 2, 3}).isEmpty());
    }
}
