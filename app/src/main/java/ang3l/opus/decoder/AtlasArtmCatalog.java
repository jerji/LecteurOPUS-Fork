package ang3l.opus.decoder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Official ARTM title catalog ({@code TitreId} -> name / zone / type / price).
 *
 * <p>This is the data from {@code projects/atlas/artm-open-data/titres.json}
 * (CC BY 4.0).  It is deliberately a <b>separate namespace</b> from the OPUS
 * card product code ({@code ContractTariff}): a {@code TitreId} is 1..1820 and
 * the card product code is the private 14/16-bit value in
 * {@code product_codes.xml}.  This class therefore never maps a product code
 * to a {@code TitreId}; callers must ask for a match using zone/type/price.
 *
 * <p>No Android imports: this runs in the plain-JVM unit tests.
 */
public final class AtlasArtmCatalog {

    /** One official ARTM fare title. */
    public static final class Title {
        public final int titreId;
        public final String name;
        public final String support;
        public final String type;
        public final String category;
        public final String zone;
        public final double price;

        Title(int titreId, String name, String support, String type,
              String category, String zone, double price) {
            this.titreId = titreId;
            this.name = name;
            this.support = support;
            this.type = type;
            this.category = category;
            this.zone = zone;
            this.price = price;
        }

        public String describe() {
            return String.format(Locale.US, "#%d %s (%s, zone %s, %.2f)",
                    titreId, name, type, zone, price);
        }
    }

    private final List<Title> titles;
    private final Map<Integer, Title> byId;

    private AtlasArtmCatalog(List<Title> titles) {
        this.titles = titles;
        this.byId = new LinkedHashMap<>();
        for (Title t : titles) byId.put(t.titreId, t);
    }

    public static AtlasArtmCatalog empty() {
        return new AtlasArtmCatalog(new ArrayList<Title>());
    }

    /**
     * Parse the {@code titres.json} shape produced by
     * {@code tools/fetch_artm_titres.py}: either the full document with a
     * {@code current} object, or a bare {@code TitreId -> title} object.
     */
    public static AtlasArtmCatalog parse(String json) {
        List<Title> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return new AtlasArtmCatalog(out);
        Object root = AtlasJson.parse(json);
        Map<String, Object> rootMap = AtlasJson.object(root);
        if (rootMap == null) return new AtlasArtmCatalog(out);
        Object current = rootMap.get("current");
        Map<String, Object> rows = AtlasJson.object(current);
        if (rows == null) rows = rootMap;
        for (Object value : rows.values()) {
            Map<String, Object> row = AtlasJson.object(value);
            if (row == null) continue;
            int id = intValue(row.get("id"), -1);
            if (id <= 0) continue;
            out.add(new Title(
                    id,
                    AtlasJson.string(row.get("name")),
                    AtlasJson.string(row.get("support")),
                    AtlasJson.string(row.get("type")),
                    AtlasJson.string(row.get("category")),
                    AtlasJson.string(row.get("zone")),
                    doubleValue(row.get("price"))));
        }
        return new AtlasArtmCatalog(out);
    }

    public int size() {
        return titles.size();
    }

    public List<Title> titles() {
        return new ArrayList<>(titles);
    }

    public Title byId(int titreId) {
        return byId.get(titreId);
    }

    /**
     * All titles matching the supplied hints.  {@code null} means "do not
     * filter on this field"; price uses a 0.005 tolerance.  An empty list
     * means the catalog is not loaded or nothing matches.
     */
    public List<Title> matchAll(String zone, String type, Double price) {
        List<Title> out = new ArrayList<>();
        if (titles.isEmpty()) return out;
        if (zone == null && type == null && price == null) return out;
        String wantZone = normZone(zone);
        String wantType = normType(type);
        for (Title t : titles) {
            if (wantZone != null && !wantZone.equals(normZone(t.zone))) continue;
            if (wantType != null && !wantType.equals(normType(t.type))) continue;
            if (price != null && Math.abs(price - t.price) > 0.005d) continue;
            out.add(t);
        }
        return out;
    }

    /**
     * A unique match, or {@code null} when zero or more than one title match.
     * Ambiguity must stay ambiguous: the caller can use {@link #matchAll} to
     * report the candidate count instead of guessing a title.
     */
    public Title match(String zone, String type, Double price) {
        List<Title> matches = matchAll(zone, type, price);
        return matches.size() == 1 ? matches.get(0) : null;
    }

    /** Zone key shared by OPUS names ({@code zone_a_b}) and ARTM ({@code AB}). */
    static String normZone(String zone) {
        if (zone == null) return null;
        String s = fold(zone).toUpperCase(Locale.US);
        s = s.replace("ZONE", "").replace("_", "")
                .replace("-", "").replace(" ", "").replace("/", "");
        if (s.isEmpty() || s.equals("ALL")) return null;
        return s;
    }

    static String normType(String type) {
        if (type == null) return null;
        String s = fold(type).toLowerCase(Locale.US).trim()
                .replace('-', ' ').replace('_', ' ').replace('/', ' ');
        while (s.contains("  ")) s = s.replace("  ", " ");
        return s.isEmpty() ? null : s;
    }

    private static String fold(String s) {
        return s.replace('é', 'e').replace('è', 'e').replace('ê', 'e')
                .replace('à', 'a').replace('â', 'a')
                .replace('ô', 'o').replace('û', 'u').replace('ç', 'c');
    }

    private static int intValue(Object value, int fallback) {
        if (value instanceof Number) return ((Number) value).intValue();
        try {
            return Integer.parseInt(AtlasJson.string(value));
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static double doubleValue(Object value) {
        if (value instanceof Number) return ((Number) value).doubleValue();
        try {
            return Double.parseDouble(AtlasJson.string(value));
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }
}
