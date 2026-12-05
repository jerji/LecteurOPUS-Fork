package ang3l.opus.decoder;

/**
 * Key conventions for raw ATLAS / deep-enumeration extras.
 *
 * <p>Most diagnostic extras are stored with a leading underscore
 * ({@code _enum_summary}). Per-file raw records use their final spelling
 * without it ({@code enum_2001}, {@code enum_2001_rec1}, {@code sfi_07_rec1},
 * {@code contract_2020_rec1}, {@code f2001}) and FCI bytes use
 * {@code _fci_2001}.
 */
final class AtlasRawKeys {

    private AtlasRawKeys() {
    }

    /** True for per-file record/line and FCI keys that keep their spelling. */
    static boolean isRawKey(String key) {
        if (key == null || key.isEmpty()) return false;
        if (key.startsWith("_fci_")) return true;
        if (key.startsWith("sfi_") || key.startsWith("contract_")) return true;
        if (key.startsWith("enum_")) {
            String rest = key.substring("enum_".length());
            if (rest.startsWith("sfi_")) return true;
            return rest.length() >= 4 && isHex4(rest);
        }
        return key.length() == 5
                && key.charAt(0) == 'f'
                && isHex4(key.substring(1));
    }

    /** True for text lines (as opposed to binary records). */
    static boolean isTextKey(String key) {
        return key != null && key.startsWith("enum_") && !key.contains("_rec");
    }

    /** Maps a JSON {@code atlas} field back to its in-app extra key. */
    static String importKey(String field) {
        if (field == null || field.isEmpty()) return field;
        if (isRawKey(field)) return field;
        return field.startsWith("_") ? field : "_" + field;
    }

    private static boolean isHex4(String value) {
        if (value.length() < 4) return false;
        for (int i = 0; i < 4; i++) {
            if (Character.digit(value.charAt(i), 16) < 0) return false;
        }
        return true;
    }
}
