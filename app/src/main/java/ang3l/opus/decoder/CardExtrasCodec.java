package ang3l.opus.decoder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Compact, version-independent encoding for {@link Card#getExtraData()}.
 *
 * <p>Diagnostic data such as the deep-enumeration report, SV response, ATR/FCI
 * and UID is kept in {@code Card.extraData}, not in the raw card XML. The
 * database must persist it separately so reopening a saved card keeps the
 * ATLAS report intact.
 */
final class CardExtrasCodec {

    private static final int MAX_ENTRIES = 10000;
    private static final int MAX_VALUE_BYTES = 16 * 1024 * 1024;

    private CardExtrasCodec() {
    }

    static byte[] encode(Map<String, byte[]> extras) {
        if (extras == null || extras.isEmpty()) return new byte[0];
        try {
            int count = 0;
            for (String key : extras.keySet()) if (key != null) count++;

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeInt(count);
            for (Map.Entry<String, byte[]> entry : extras.entrySet()) {
                String key = entry.getKey();
                byte[] value = entry.getValue();
                if (key == null) continue;
                out.writeUTF(key);
                if (value == null) {
                    out.writeInt(-1);
                } else {
                    out.writeInt(value.length);
                    out.write(value);
                }
            }
            out.flush();
            return buffer.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    static Map<String, byte[]> decode(byte[] data) {
        Map<String, byte[]> extras = new HashMap<>();
        if (data == null || data.length == 0) return extras;
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            int count = in.readInt();
            if (count < 0 || count > MAX_ENTRIES) return extras;
            for (int i = 0; i < count; i++) {
                String key = in.readUTF();
                int length = in.readInt();
                if (length == -1) {
                    extras.put(key, null);
                } else if (length < 0 || length > MAX_VALUE_BYTES) {
                    return extras;
                } else {
                    byte[] value = new byte[length];
                    in.readFully(value);
                    extras.put(key, value);
                }
            }
        } catch (IOException ignored) {
            // A truncated or old blob must not prevent the card from opening.
        }
        return extras;
    }
}
