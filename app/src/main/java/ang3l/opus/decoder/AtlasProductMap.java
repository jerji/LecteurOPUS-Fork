package ang3l.opus.decoder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Operator-aware OPUS product-code map.
 *
 * <p>Source data is {@code res/xml/product_codes.xml}.  Each {@code product}
 * entry may carry an {@code operator} attribute (the decoded card operator /
 * {@code ContractProvider}).  Resolution order is:
 *
 * <ol>
 *   <li>{@code (operatorId, code)} — source {@code operator};</li>
 *   <li>{@code (0, code)} — source {@code global};</li>
 *   <li>optional ARTM zone/type/price match — source {@code ARTM};</li>
 *   <li>otherwise source {@code unknown}, with the raw code/operator and the
 *       explicit {@code <unmapped>} reason when one is recorded.</li>
 * </ol>
 *
 * <p>The ARTM fallback is intentionally a <b>hint</b> match: the private OPUS
 * product code never maps to an ARTM {@code TitreId} here.  A title is only
 * returned from the ARTM catalog when the caller supplies zone/type/price and
 * exactly one title matches.
 *
 * <p>No Android imports: the XML parser is a small tag/attribute scanner so
 * the same code runs in app and plain-JVM tests.  The app loader
 * ({@link Contract#loadProductCodes}) feeds the same builder from
 * {@code XmlResourceParser}.
 */
public final class AtlasProductMap {

    /** Where a successful/failed lookup came from. */
    public enum Source {
        OPERATOR("operator"),
        GLOBAL("global"),
        ARTM("ARTM"),
        UNKNOWN("unknown");

        public final String label;

        Source(String label) {
            this.label = label;
        }
    }

    /** One product entry from the XML (mapped or explicitly unmapped). */
    public static final class Entry {
        public final int code;
        public final int operatorId;
        public final String name;
        public final String evidence;
        public final String reason;
        public final boolean mapped;

        Entry(int code, int operatorId, String name, String evidence,
              String reason, boolean mapped) {
            this.code = code;
            this.operatorId = operatorId;
            this.name = name;
            this.evidence = evidence;
            this.reason = reason;
            this.mapped = mapped;
        }

        public String codeHex() {
            return String.format(Locale.US, "%04X", code);
        }

        public boolean isGlobal() {
            return operatorId == 0;
        }
    }

    /** Result of a lookup, including provenance for the diagnostics view. */
    public static final class Lookup {
        public final int code;
        public final int operatorId;
        public final String name;
        public final Source source;
        public final String detail;
        public final Integer artmTitreId;
        public final String artmZone;
        public final String artmType;
        public final Double artmPrice;
        public final int artmCandidateCount;

        Lookup(int code, int operatorId, String name, Source source, String detail,
               Integer artmTitreId, String artmZone, String artmType,
               Double artmPrice, int artmCandidateCount) {
            this.code = code;
            this.operatorId = operatorId;
            this.name = name;
            this.source = source;
            this.detail = detail;
            this.artmTitreId = artmTitreId;
            this.artmZone = artmZone;
            this.artmType = artmType;
            this.artmPrice = artmPrice;
            this.artmCandidateCount = artmCandidateCount;
        }

        public boolean mapped() {
            return name != null;
        }

        public String codeHex() {
            return String.format(Locale.US, "%04X", code);
        }

        public String operatorName() {
            return AtlasCatalog.operatorName(operatorId);
        }

        /** Compact one-line diagnostic (source + raw code/operator + name). */
        public String summary() {
            StringBuilder sb = new StringBuilder();
            sb.append("source=").append(source.label)
                    .append(" code=0x").append(codeHex())
                    .append(" operator=").append(operatorId);
            String opName = operatorName();
            if (opName != null) sb.append(" (").append(opName).append(')');
            if (name != null) {
                sb.append(" name=\"").append(name).append('"');
            } else {
                sb.append(" name=UNKNOWN");
            }
            if (artmTitreId != null) {
                sb.append(" ARTM TitreId=").append(artmTitreId);
            }
            if (detail != null && !detail.isEmpty()) {
                sb.append(" detail=").append(detail);
            }
            return sb.toString();
        }
    }

    private final Map<Long, Entry> mapped;
    private final Map<Long, Entry> unmapped;
    private final AtlasArtmCatalog artm;

    private AtlasProductMap(Map<Long, Entry> mapped, Map<Long, Entry> unmapped,
                            AtlasArtmCatalog artm) {
        this.mapped = mapped;
        this.unmapped = unmapped;
        this.artm = artm;
    }

    public static AtlasProductMap empty() {
        return new Builder().build();
    }

    /** Build the map from the plain-text XML (used by tests and tooling). */
    public static AtlasProductMap parseXml(String xml) {
        Builder builder = new Builder();
        if (xml == null) return builder.build();
        Matcher tag = Pattern.compile("<(product|unmapped)\\b([^>]*)/?>",
                Pattern.CASE_INSENSITIVE).matcher(xml);
        while (tag.find()) {
            String kind = tag.group(1).toLowerCase(Locale.US);
            Map<String, String> attrs = attributes(tag.group(2));
            int code = parseCode(attrs.get("code"));
            if (code < 0) continue;
            int operator = parseOperator(attrs.get("operator"));
            if ("product".equals(kind)) {
                String name = unescape(attrs.get("name"));
                if (name != null && !name.isEmpty()) {
                    builder.addProduct(code, operator, name,
                            unescape(attrs.get("source")));
                }
            } else {
                builder.addUnmapped(code, operator, unescape(attrs.get("reason")));
            }
        }
        return builder.build();
    }

    public static AtlasProductMap parse(InputStream in) throws IOException {
        if (in == null) return empty();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) >= 0) out.write(buffer, 0, read);
        return parseXml(new String(out.toByteArray(), StandardCharsets.UTF_8));
    }

    public int mappedCount() {
        return mapped.size();
    }

    public int unmappedCount() {
        return unmapped.size();
    }

    public int operatorEntryCount() {
        int count = 0;
        for (Entry e : mapped.values()) if (e.operatorId != 0) count++;
        return count;
    }

    public int globalEntryCount() {
        int count = 0;
        for (Entry e : mapped.values()) if (e.operatorId == 0) count++;
        return count;
    }

    public List<Entry> entries() {
        return new ArrayList<>(mapped.values());
    }

    public List<Entry> unmappedEntries() {
        return new ArrayList<>(unmapped.values());
    }

    public AtlasArtmCatalog artmCatalog() {
        return artm;
    }

    public boolean hasArtm() {
        return artm != null && artm.size() > 0;
    }

    /** Operator-first lookup with global fallback and no ARTM hints. */
    public Lookup lookup(int operatorId, int code) {
        return lookup(operatorId, code, null, null, null);
    }

    /** True when {@code name} is a product name known to the catalog. */
    public boolean knowsProductName(String name) {
        if (name == null || name.isEmpty()) return false;
        for (Entry entry : mapped.values()) {
            if (entry.name != null && entry.name.equals(name)) return true;
        }
        for (Entry entry : unmapped.values()) {
            if (entry.name != null && entry.name.equals(name)) return true;
        }
        return false;
    }

    /**
     * Operator-first lookup, global fallback, then an unambiguous ARTM
     * zone/type/price match.  The ARTM branch is only tried when the product
     * code itself is not mapped and at least one hint is present.
     */
    public Lookup lookup(int operatorId, int code, String zone, String type, Double price) {
        Entry entry = mapped.get(key(operatorId, code));
        Source source = operatorId == 0 ? Source.GLOBAL : Source.OPERATOR;
        if (entry == null) {
            entry = mapped.get(key(0, code));
            source = Source.GLOBAL;
        }
        if (entry != null) {
            return new Lookup(code, operatorId, entry.name, source,
                    entry.evidence, null, null, null, null, 0);
        }

        Entry explicit = unmapped.get(key(operatorId, code));
        if (explicit == null) explicit = unmapped.get(key(0, code));

        if (artm != null && (zone != null || type != null || price != null)) {
            List<AtlasArtmCatalog.Title> matches = artm.matchAll(zone, type, price);
            if (matches.size() == 1) {
                AtlasArtmCatalog.Title title = matches.get(0);
                return new Lookup(code, operatorId, title.name, Source.ARTM,
                        "matched by zone/type/price; not a product-code claim",
                        title.titreId, zone, type, price, 1);
            }
            String detail = matches.isEmpty()
                    ? "no ARTM title for the supplied zone/type/price"
                    : matches.size() + " ambiguous ARTM titles for zone/type/price";
            return new Lookup(code, operatorId, null, Source.UNKNOWN,
                    explicit != null ? explicit.reason + "; " + detail : detail,
                    null, zone, type, price, matches.size());
        }

        String detail = explicit != null
                ? "explicitly unmapped: code 0x" + String.format(Locale.US, "%04X", code)
                + ": " + explicit.reason
                : "code not in product_codes.xml for this operator or globally";
        return new Lookup(code, operatorId, null, Source.UNKNOWN, detail,
                null, zone, type, price, 0);
    }

    private static long key(int operatorId, int code) {
        return ((long) (operatorId & 0xFFFF) << 16) | (code & 0xFFFF);
    }

    private static Map<String, String> attributes(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = Pattern.compile("([A-Za-z_][\\w.-]*)\\s*=\\s*\"([^\"]*)\"")
                .matcher(text == null ? "" : text);
        while (m.find()) out.put(m.group(1), m.group(2));
        return out;
    }

    private static int parseCode(String value) {
        if (value == null) return -1;
        try {
            String s = value.trim();
            if (s.startsWith("0x") || s.startsWith("0X")) {
                return Integer.parseInt(s.substring(2), 16);
            }
            return Integer.parseInt(s, 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int parseOperator(String value) {
        if (value == null || value.trim().isEmpty()) return 0;
        try {
            String s = value.trim();
            if (s.startsWith("0x") || s.startsWith("0X")) {
                return Integer.parseInt(s.substring(2), 16);
            }
            return Integer.parseInt(s, 10);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String unescape(String value) {
        if (value == null) return null;
        return value.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'");
    }

    /** Builder shared by the plain-XML parser and the Android loader. */
    public static final class Builder {
        private final List<Entry> mapped = new ArrayList<>();
        private final List<Entry> unmapped = new ArrayList<>();
        private AtlasArtmCatalog artm;

        public Builder addProduct(int code, int operatorId, String name,
                                  String evidence) {
            mapped.add(new Entry(code, operatorId, name, evidence, null, true));
            return this;
        }

        public Builder addUnmapped(int code, int operatorId, String reason) {
            unmapped.add(new Entry(code, operatorId, null, null, reason, false));
            return this;
        }

        public Builder artm(AtlasArtmCatalog catalog) {
            this.artm = catalog;
            return this;
        }

        public AtlasProductMap build() {
            Map<Long, Entry> mappedByKey = new LinkedHashMap<>();
            for (Entry e : mapped) mappedByKey.put(key(e.operatorId, e.code), e);
            Map<Long, Entry> unmappedByKey = new LinkedHashMap<>();
            for (Entry e : unmapped) unmappedByKey.put(key(e.operatorId, e.code), e);
            return new AtlasProductMap(mappedByKey, unmappedByKey, artm);
        }
    }
}
