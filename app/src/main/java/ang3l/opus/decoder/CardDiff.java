package ang3l.opus.decoder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Human-readable differences between two scans of a card.
 *
 * <p>Products are matched by code + name and aggregated, so a multi-product
 * OPUS card is compared by what it contains rather than by the physical order
 * of its contract records.
 */
public final class CardDiff {

    private static final int MAX_LINES = 12;

    private CardDiff() {
    }

    /** Changes from {@code older} to {@code newer}. Never empty. */
    public static List<String> between(Card older, Card newer) {
        List<String> out = new ArrayList<>();
        if (newer == null) {
            out.add("No card data");
            return out;
        }
        if (older == null) {
            out.add("First scan");
            return out;
        }
        diffExpiry(out, older, newer);
        diffProducts(out, older, newer);
        diffTrips(out, older, newer);
        diffExtras(out, older, newer);
        if (out.isEmpty()) out.add("No change");
        return out;
    }

    private static void diffExpiry(List<String> out, Card older, Card newer) {
        Calendar before = older.getExpirationDate();
        Calendar after = newer.getExpirationDate();
        if (before != null && after != null && !sameDay(before, after)) {
            out.add("Expiry: " + date(before) + " → " + date(after));
        }
    }

    private static void diffProducts(List<String> out, Card older, Card newer) {
        Map<String, ProductState> before = products(older);
        Map<String, ProductState> after = products(newer);

        for (Map.Entry<String, ProductState> entry : after.entrySet()) {
            ProductState now = entry.getValue();
            ProductState then = before.get(entry.getKey());
            if (then == null) {
                out.add("+ " + now.name);
                continue;
            }
            if (then.trips != now.trips) {
                out.add(now.name + ": " + then.trips + " → " + now.trips + " trips");
            }
            if (then.validityEnd != null && now.validityEnd != null
                    && !sameDay(then.validityEnd, now.validityEnd)) {
                out.add(now.name + " valid: " + date(then.validityEnd)
                        + " → " + date(now.validityEnd));
            }
            if (then.status != null && now.status != null
                    && !then.status.equals(now.status)) {
                out.add(now.name + ": " + then.status + " → " + now.status);
            }
        }
        for (Map.Entry<String, ProductState> entry : before.entrySet()) {
            if (!after.containsKey(entry.getKey())) {
                out.add("− " + entry.getValue().name);
            }
        }
        trim(out);
    }

    private static void diffTrips(List<String> out, Card older, Card newer) {
        Set<String> before = new HashSet<>();
        if (older.getTrip() != null) {
            for (Trip trip : older.getTrip()) before.add(trip.getRawHex());
        }
        int added = 0;
        if (newer.getTrip() != null) {
            for (Trip trip : newer.getTrip()) {
                if (!before.contains(trip.getRawHex())) added++;
            }
        }
        if (added > 0) {
            out.add(added + " new trip" + (added != 1 ? "s" : ""));
            trim(out);
        }
    }

    private static void diffExtras(List<String> out, Card older, Card newer) {
        Map<String, byte[]> before = older.getExtraData();
        Map<String, byte[]> after = newer.getExtraData();
        if (before == null) before = java.util.Collections.emptyMap();
        if (after == null) after = java.util.Collections.emptyMap();

        diffFoundFiles(out, before.get("_found_files"), after.get("_found_files"));
        if (changed(before.get("_enum_report"), after.get("_enum_report"))) {
            out.add("Deep scan report changed");
        } else if (changed(before.get("_enum_summary"), after.get("_enum_summary"))) {
            out.add("Deep scan summary changed");
        } else if (changed(before.get("_enum_files"), after.get("_enum_files"))) {
            out.add("Deep scan file details changed");
        }

        if (changed(before.get("_sv_get"), after.get("_sv_get"))
                || changed(before.get("_sv_get_raw"), after.get("_sv_get_raw"))) {
            out.add("Stored-value response changed");
        }
        if (changed(before.get("_sv_get_sw"), after.get("_sv_get_sw"))) {
            out.add("Stored-value status changed");
        }
        int readRule = countChangedByPrefix(before, after, "_readrule_")
                + countChangedByPrefix(before, after, "_read_rule_");
        if (readRule > 0) {
            out.add("Read-rule records changed (" + readRule + ")");
        }

        if (changed(before.get("_atr_hist"), after.get("_atr_hist"))) {
            out.add("ATR changed");
        }
        if (changed(before.get("_ats_hi"), after.get("_ats_hi"))) {
            out.add("ATS changed");
        }
        if (changed(before.get("_uid"), after.get("_uid"))) {
            out.add("Serial changed");
        }
        if (changed(before.get("_card_tech"), after.get("_card_tech"))) {
            out.add("Card technology changed");
        }
        if (changed(before.get("_tech"), after.get("_tech"))) {
            out.add("Technologies changed");
        }

        int other = countOtherChanges(before, after);
        if (other > 0) {
            out.add("Other diagnostics changed (" + other + ")");
        }
        trim(out);
    }

    private static void diffFoundFiles(List<String> out, byte[] beforeRaw, byte[] afterRaw) {
        Set<String> before = fids(beforeRaw);
        Set<String> after = fids(afterRaw);
        if (before.isEmpty() && after.isEmpty()) return;
        Set<String> added = new HashSet<>(after);
        added.removeAll(before);
        Set<String> removed = new HashSet<>(before);
        removed.removeAll(after);
        if (added.isEmpty() && removed.isEmpty()) return;

        StringBuilder line = new StringBuilder("Deep scan files:");
        appendFids(line, "+", added);
        appendFids(line, "−", removed);
        out.add(line.toString());
    }

    private static Set<String> fids(byte[] raw) {
        Set<String> out = new HashSet<>();
        if (raw == null) return out;
        String text = new String(raw, java.nio.charset.StandardCharsets.UTF_8);
        for (String part : text.split(",")) {
            String fid = part.trim().toUpperCase(Locale.US);
            if (!fid.isEmpty()) out.add(fid);
        }
        return out;
    }

    private static void appendFids(StringBuilder line, String sign, Set<String> fids) {
        if (fids.isEmpty()) return;
        line.append(' ').append(sign);
        int shown = 0;
        for (String fid : fids) {
            if (shown > 0) line.append(',');
            line.append(fid);
            if (++shown == 4) {
                line.append('…');
                break;
            }
        }
    }

    private static boolean changed(byte[] before, byte[] after) {
        return !java.util.Arrays.equals(before, after);
    }

    private static int countChangedByPrefix(Map<String, byte[]> before,
                                            Map<String, byte[]> after, String prefix) {
        Set<String> keys = new HashSet<>();
        keys.addAll(before.keySet());
        keys.addAll(after.keySet());
        int count = 0;
        for (String key : keys) {
            if (key.startsWith(prefix) && changed(before.get(key), after.get(key))) {
                count++;
            }
        }
        return count;
    }

    private static int countOtherChanges(Map<String, byte[]> before,
                                         Map<String, byte[]> after) {
        Set<String> keys = new HashSet<>();
        keys.addAll(before.keySet());
        keys.addAll(after.keySet());
        int count = 0;
        for (String key : keys) {
            if (HANDLED_EXTRAS.contains(key)) continue;
            boolean handledPrefix = false;
            for (String prefix : HANDLED_PREFIXES) {
                if (key.startsWith(prefix)) {
                    handledPrefix = true;
                    break;
                }
            }
            if (!handledPrefix && changed(before.get(key), after.get(key))) count++;
        }
        return count;
    }

    private static final Set<String> HANDLED_EXTRAS = new HashSet<>(java.util.Arrays.asList(
            "_found_files", "_enum_report", "_enum_summary", "_enum_files",
            "_sv_get", "_sv_get_raw", "_sv_get_sw",
            "_atr_hist", "_ats_hi", "_uid", "_card_tech", "_tech"));

    private static final String[] HANDLED_PREFIXES = {
            "_readrule_", "_read_rule_"
    };

    private static Map<String, ProductState> products(Card card) {
        Map<String, ProductState> out = new LinkedHashMap<>();
        if (card.getContract() == null) return out;
        for (Contract contract : card.getContract()) {
            String name = productName(contract);
            String key = contract.getProductLookupCode() + "|" + name;
            ProductState state = out.get(key);
            if (state == null) {
                state = new ProductState(name);
                out.put(key, state);
            }
            state.trips += contract.getTicketCount();
            Calendar end = validityEnd(contract);
            if (end != null && (state.validityEnd == null || end.after(state.validityEnd))) {
                state.validityEnd = end;
            }
            String status = contract.getContractStatusName();
            if (status != null && !status.isEmpty()) state.status = status;
        }
        return out;
    }

    private static void trim(List<String> lines) {
        if (lines.size() <= MAX_LINES) return;
        List<String> kept = new ArrayList<>(lines.subList(0, MAX_LINES));
        kept.add("…");
        lines.clear();
        lines.addAll(kept);
    }

    private static String productName(Contract contract) {
        String name = contract.getProductName();
        return name == null || name.isEmpty() ? "Unknown product" : name;
    }

    private static Calendar validityEnd(Contract contract) {
        return contract.getValidityEnd() != null
                ? contract.getValidityEnd()
                : contract.getValidityDate();
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    static String date(Calendar calendar) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(calendar.getTime());
    }

    private static final class ProductState {
        final String name;
        int trips;
        Calendar validityEnd;
        String status;

        ProductState(String name) {
            this.name = name;
        }
    }
}
