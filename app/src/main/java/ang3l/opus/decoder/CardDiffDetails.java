package ang3l.opus.decoder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Itemized before/after view of the diagnostic extras that changed between
 * two reads. Complements {@link CardDiff}'s one-line summaries.
 */
final class CardDiffDetails {

    private static final Set<String> TEXT_KEYS = new HashSet<>(Arrays.asList(
            "_sv_get_sw", "_sv_get_mode", "_apdu_log", "_card_tech", "_tech",
            "_tag_description", "_read_rule_read", "_enum_summary", "_enum_report",
            "_enum_files", "_enum_mode", "_enum_discovery", "_enum_probes",
            "_found_files", "_page3_ticket_bitmap"));

    private static final int MAX_TEXT = 800;
    private static final int MAX_HEX_BYTES = 64;

    private CardDiffDetails() {
    }

    static String build(Card older, Card newer) {
        if (older == null || newer == null) {
            return "No card data to compare.";
        }
        Map<String, byte[]> before = older.getExtraData();
        Map<String, byte[]> after = newer.getExtraData();
        if (before == null) before = java.util.Collections.emptyMap();
        if (after == null) after = java.util.Collections.emptyMap();

        Set<String> keys = new HashSet<>();
        keys.addAll(before.keySet());
        keys.addAll(after.keySet());
        List<String> sorted = new ArrayList<>(keys);
        sorted.sort((a, b) -> {
            int category = Integer.compare(category(a), category(b));
            return category != 0 ? category : a.compareTo(b);
        });

        StringBuilder sb = new StringBuilder("Diagnostic details\n\n");
        int changed = 0;
        for (String key : sorted) {
            byte[] a = before.get(key);
            byte[] b = after.get(key);
            if (Arrays.equals(a, b)) continue;
            changed++;
            sb.append(label(key)).append("  [").append(key).append("]\n");
            sb.append("  before: ").append(format(key, a)).append('\n');
            sb.append("  after : ").append(format(key, b)).append("\n\n");
        }
        if (changed == 0) {
            sb.append("No diagnostic fields changed.\n");
        } else {
            sb.insert(sb.indexOf("\n\n") + 2,
                    "(" + changed + " field" + (changed != 1 ? "s" : "") + " changed)\n\n");
        }
        return sb.toString();
    }

    private static int category(String key) {
        if (key.startsWith("_enum_") || key.startsWith("enum_")
                || key.equals("_found_files") || key.equals("_directory")
                || key.equals("_enumerate")) {
            return 0;
        }
        if (key.startsWith("_fci_") || key.startsWith("sfi_") || key.startsWith("contract_")
                || (key.length() == 5 && key.charAt(0) == 'f')) {
            return 1;
        }
        if (key.startsWith("_sv_")) return 2;
        if (key.startsWith("_readrule_") || key.startsWith("_read_rule_")) return 3;
        if (key.startsWith("_atr_") || key.startsWith("_ats_") || key.equals("_uid")
                || key.startsWith("_nfcb_") || key.equals("_atqa") || key.equals("_sak")
                || key.equals("_aid") || key.equals("_icc") || key.equals("_card_tech")
                || key.equals("_tech") || key.equals("_tag_description")
                || key.equals("_version")) {
            return 4;
        }
        return 5;
    }

    private static String label(String key) {
        if (key.equals("_found_files")) return "Deep scan found files";
        if (key.equals("_enum_summary")) return "Deep scan summary";
        if (key.equals("_enum_report")) return "Deep scan report";
        if (key.equals("_enum_files")) return "Deep scan files JSON";
        if (key.equals("_enum_mode")) return "Deep scan mode";
        if (key.equals("_enum_discovery")) return "Deep scan discovery";
        if (key.equals("_enum_probes")) return "Deep scan probes";

        if (key.startsWith("enum_sfi_")) {
            return "SFI " + hex(idOf(key.substring("enum_sfi_".length())))
                    + recordSuffix(key);
        }
        if (key.startsWith("enum_")) {
            return "File 0x" + hex(idOf(key.substring("enum_".length())))
                    + recordSuffix(key);
        }
        if (key.startsWith("sfi_")) {
            return "SFI " + hex(idOf(key.substring("sfi_".length())))
                    + recordSuffix(key);
        }
        if (key.startsWith("contract_")) {
            return "Contract 0x" + hex(idOf(key.substring("contract_".length())))
                    + recordSuffix(key);
        }
        if (key.startsWith("_fci_")) return "FCI " + key.substring("_fci_".length());
        if (key.length() == 5 && key.charAt(0) == 'f') {
            return "Raw file 0x" + key.substring(1);
        }

        if (key.equals("_uid")) return "Serial";
        if (key.equals("_atr_hist")) return "ATR history";
        if (key.equals("_ats_hi")) return "ATS";
        if (key.equals("_sv_get")) return "Stored-value response";
        if (key.equals("_sv_get_raw")) return "Stored-value raw";
        if (key.equals("_sv_get_sw")) return "Stored-value status";
        if (key.equals("_sv_get_mode")) return "Stored-value mode";
        if (key.equals("_card_tech")) return "Card technology";
        if (key.equals("_tech")) return "Technologies";
        if (key.equals("_tag_description")) return "Tag description";
        if (key.equals("_read_rule_read")) return "Read-rule read";
        if (key.equals("_apdu_log")) return "APDU log";
        if (key.equals("_page3_ticket_bitmap")) return "Page-3 ticket bitmap";
        if (key.equals("_environment")) return "Environment";
        if (key.equals("_bcl")) return "BCL";
        if (key.equals("_directory")) return "Directory";
        if (key.equals("_pages")) return "Raw pages";
        if (key.equals("_version")) return "Version";
        if (key.equals("_atqa")) return "ATQA";
        if (key.equals("_sak")) return "SAK";
        if (key.equals("_aid")) return "AID";
        if (key.equals("_icc")) return "ICC";
        if (key.equals("_nfcb_appdata")) return "NFC-B app data";
        if (key.equals("_nfcb_protocol")) return "NFC-B protocol";
        return "Diagnostic";
    }

    private static String idOf(String value) {
        int cut = value.indexOf("_rec");
        return cut >= 0 ? value.substring(0, cut) : value;
    }

    private static String recordSuffix(String key) {
        int cut = key.indexOf("_rec");
        return cut >= 0 ? " record " + key.substring(cut + 4) : "";
    }

    private static String hex(String value) {
        return value == null || value.isEmpty() ? "?" : value;
    }

    private static String format(String key, byte[] value) {
        if (value == null) return "(absent)";
        if (isText(key)) {
            return truncate(new String(value, StandardCharsets.UTF_8))
                    + "  (" + value.length + " bytes)";
        }
        return AtlasCatalog.hex(value, MAX_HEX_BYTES)
                + "  (" + value.length + " bytes)";
    }

    private static boolean isText(String key) {
        return TEXT_KEYS.contains(key) || AtlasRawKeys.isTextKey(key);
    }

    private static String truncate(String value) {
        if (value.length() <= MAX_TEXT) return value;
        return value.substring(0, MAX_TEXT) + "…";
    }
}
