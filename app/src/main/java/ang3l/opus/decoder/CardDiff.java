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

    private static final int MAX_LINES = 8;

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
