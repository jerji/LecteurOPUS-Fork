package ang3l.opus.decoder;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CardDatabase extends SQLiteOpenHelper {
    private static final String DB_NAME = "card_history.db";
    private static final int DB_VERSION = 3;

    /** Sort orders for {@link #queryCards}. */
    public static final int SORT_RECENT = 0;
    public static final int SORT_OLDEST = 1;
    public static final int SORT_NAME = 2;
    public static final int SORT_SCANS = 3;

    private static final String TABLE = "scanned_cards";
    private static final String COL_ID = "id";
    private static final String COL_SCAN_TIME = "scan_time";
    private static final String COL_CARD_TYPE = "card_type";
    private static final String COL_PRODUCT_CODE = "product_code";
    private static final String COL_PRODUCT_NAME = "product_name";
    private static final String COL_RAW_XML = "raw_xml";
    private static final String COL_UID = "uid";
    private static final String COL_OPERATOR = "operator_id";
    private static final String COL_EXTRA = "extra_data";

    private static CardDatabase instance;

    public static synchronized CardDatabase getInstance(Context ctx) {
        if (instance == null) {
            instance = new CardDatabase(ctx.getApplicationContext());
        }
        return instance;
    }

    private CardDatabase(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " (" +
                COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT," +
                COL_SCAN_TIME + " INTEGER NOT NULL," +
                COL_CARD_TYPE + " TEXT," +
                COL_PRODUCT_CODE + " INTEGER DEFAULT 0," +
                COL_PRODUCT_NAME + " TEXT," +
                COL_RAW_XML + " TEXT," +
                COL_UID + " TEXT," +
                COL_OPERATOR + " INTEGER DEFAULT 0," +
                COL_EXTRA + " BLOB)");
        createIndexes(db);
    }

    private static void createIndexes(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scanned_uid ON " + TABLE + "(" + COL_UID + ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scanned_time ON " + TABLE + "(" + COL_SCAN_TIME + ")");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Keep the user's scan history. Version 2 adds the diagnostic extras
        // blob (deep-enumeration report, SV/ATR/FCI/UID bytes, etc.).
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN " + COL_EXTRA + " BLOB");
        }
        // Version 3 backfills the serial number that older builds captured in
        // the extras blob but never copied to the uid column.
        if (oldVersion < 3) {
            backfillUids(db);
        }
        createIndexes(db);
    }

    /**
     * Copies the captured tag id ({@code _uid}) into the {@code uid} column
     * for rows written before serial capture was wired up.
     */
    private static void backfillUids(SQLiteDatabase db) {
        Cursor c = db.rawQuery(
                "SELECT " + COL_ID + "," + COL_CARD_TYPE + "," + COL_EXTRA +
                        " FROM " + TABLE +
                        " WHERE " + COL_UID + " IS NULL OR " + COL_UID + " = ''",
                null);
        Map<Long, String> updates = new HashMap<>();
        while (c.moveToNext()) {
            long id = c.getLong(0);
            String type = c.getString(1);
            byte[] extras = c.getBlob(2);
            Map<String, byte[]> decoded = CardExtrasCodec.decode(extras);
            byte[] raw = decoded.get("_uid");
            if (raw == null || raw.length == 0) continue;
            updates.put(id, serialFor(type, raw));
        }
        c.close();
        if (updates.isEmpty()) return;
        db.beginTransaction();
        try {
            for (Map.Entry<Long, String> e : updates.entrySet()) {
                db.execSQL("UPDATE " + TABLE + " SET " + COL_UID + "=? WHERE " + COL_ID + "=?",
                        new Object[]{e.getValue(), e.getKey()});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Normalizes a tag id to a stable, type-prefixed serial string. */
    static String serialFor(String cardType, byte[] raw) {
        if (raw == null || raw.length == 0) return "";
        String type = (cardType == null || cardType.isEmpty()) ? "CARD" : cardType;
        return type + ":" + AtlasCatalog.hex(raw);
    }

    /** Extracts the serial (tag id) from a freshly scanned card. */
    private static String serialFor(Card card) {
        byte[] raw = null;
        Map<String, byte[]> extras = card.getExtraData();
        if (extras != null) raw = extras.get("_uid");
        if ((raw == null || raw.length == 0) && card.getUid() != null) {
            raw = card.getUid();
        }
        if (raw == null || raw.length == 0) return "";
        String type = card.getType() != null ? card.getType().name() : "CARD";
        return serialFor(type, raw);
    }

    public long saveCard(Card card) {
        SQLiteDatabase db = getWritableDatabase();
        String rawXml = card.getRawSerialize();
        if (rawXml == null || rawXml.isEmpty()) return -1;

        String type = card.getType().name();
        int productCode = card.getProductCode();
        String productName = "Unknown";
        int operatorId = 0;
        String uid = serialFor(card);

        if (card.getContract() != null && card.getContract().size() > 0) {
            Contract c = card.getContract().get(0);
            // MIFARE history should show the real 14-bit product code, not
            // the legacy collapsed page-5 code.  OPUS is unchanged.
            productCode = c.getProductLookupCode();
            productName = c.getProductName();
            operatorId = c.getOperatorId();
        }

        SQLiteStatement stmt = db.compileStatement(
                "INSERT INTO " + TABLE + " (" +
                COL_SCAN_TIME + "," + COL_CARD_TYPE + "," + COL_PRODUCT_CODE + "," +
                COL_PRODUCT_NAME + "," + COL_RAW_XML + "," + COL_UID + "," + COL_OPERATOR +
                "," + COL_EXTRA + ") VALUES (?,?,?,?,?,?,?,?)");

        stmt.bindLong(1, System.currentTimeMillis());
        stmt.bindString(2, type);
        stmt.bindLong(3, productCode);
        stmt.bindString(4, productName);
        stmt.bindString(5, rawXml);
        stmt.bindString(6, uid);
        stmt.bindLong(7, operatorId);
        stmt.bindBlob(8, CardExtrasCodec.encode(card.getExtraData()));

        long id = stmt.executeInsert();
        stmt.close();
        return id;
    }

    public List<CardEntry> getRecentCards(int limit) {
        List<CardEntry> cards = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT * FROM " + TABLE + " ORDER BY " + COL_SCAN_TIME + " DESC LIMIT ?",
                new String[]{String.valueOf(limit)});

        while (c.moveToNext()) {
            CardEntry entry = new CardEntry();
            entry.id = c.getLong(c.getColumnIndexOrThrow(COL_ID));
            entry.scanTime = c.getLong(c.getColumnIndexOrThrow(COL_SCAN_TIME));
            entry.cardType = c.getString(c.getColumnIndexOrThrow(COL_CARD_TYPE));
            entry.productCode = c.getInt(c.getColumnIndexOrThrow(COL_PRODUCT_CODE));
            entry.productName = c.getString(c.getColumnIndexOrThrow(COL_PRODUCT_NAME));
            entry.rawXml = c.getString(c.getColumnIndexOrThrow(COL_RAW_XML));
            entry.uid = c.getString(c.getColumnIndexOrThrow(COL_UID));
            entry.operatorId = c.getInt(c.getColumnIndexOrThrow(COL_OPERATOR));
            entry.extraData = CardExtrasCodec.decode(
                    c.getBlob(c.getColumnIndexOrThrow(COL_EXTRA)));
            cards.add(entry);
        }
        c.close();
        return cards;
    }

    /**
     * Returns cards for the history list, optionally collapsed to one row per
     * physical serial number.
     *
     * @param search     free-text match on name, serial, type or product code
     * @param sort       one of {@link #SORT_RECENT}, {@link #SORT_OLDEST},
     *                   {@link #SORT_NAME}, {@link #SORT_SCANS}
     * @param groupByUid when true, returns the latest scan of each serial plus
     *                   its scan count; scans with no serial stay separate
     */
    public List<CardEntry> queryCards(String search, int sort, boolean groupByUid) {
        String term = search == null ? "" : search.trim();
        boolean hasTerm = !term.isEmpty();
        String like = "%" + term + "%";

        String inner;
        if (groupByUid) {
            inner = "SELECT s.*,"
                    + " (SELECT COUNT(*) FROM " + TABLE + " x WHERE x." + COL_UID + " = s." + COL_UID + ") AS scan_count,"
                    + " s." + COL_SCAN_TIME + " AS last_seen"
                    + " FROM " + TABLE + " s"
                    + " WHERE s." + COL_UID + " IS NOT NULL AND s." + COL_UID + " <> ''"
                    + "   AND s." + COL_ID + " = (SELECT x." + COL_ID + " FROM " + TABLE + " x"
                    + "        WHERE x." + COL_UID + " = s." + COL_UID
                    + "        ORDER BY x." + COL_SCAN_TIME + " DESC, x." + COL_ID + " DESC LIMIT 1)"
                    + " UNION ALL "
                    + " SELECT s.*, 1 AS scan_count, s." + COL_SCAN_TIME + " AS last_seen"
                    + " FROM " + TABLE + " s"
                    + " WHERE s." + COL_UID + " IS NULL OR s." + COL_UID + " = ''";
        } else {
            inner = "SELECT *, 1 AS scan_count, " + COL_SCAN_TIME + " AS last_seen FROM " + TABLE;
        }

        StringBuilder sql = new StringBuilder("SELECT * FROM (").append(inner).append(")");
        List<String> args = new ArrayList<>();
        if (hasTerm) {
            sql.append(" WHERE (")
                    .append(COL_PRODUCT_NAME).append(" LIKE ? COLLATE NOCASE")
                    .append(" OR ").append(COL_UID).append(" LIKE ? COLLATE NOCASE")
                    .append(" OR ").append(COL_CARD_TYPE).append(" LIKE ? COLLATE NOCASE")
                    .append(" OR printf('%04X', ").append(COL_PRODUCT_CODE)
                    .append(") LIKE ? COLLATE NOCASE)");
            for (int i = 0; i < 4; i++) args.add(like);
        }
        sql.append(" ORDER BY ").append(orderBy(sort));

        Cursor c = getReadableDatabase().rawQuery(sql.toString(), args.toArray(new String[0]));
        List<CardEntry> cards = new ArrayList<>();
        while (c.moveToNext()) cards.add(readEntry(c));
        c.close();
        return cards;
    }

    private static String orderBy(int sort) {
        switch (sort) {
            case SORT_OLDEST:
                return "last_seen ASC, id ASC";
            case SORT_NAME:
                return "product_name COLLATE NOCASE ASC, last_seen DESC";
            case SORT_SCANS:
                return "scan_count DESC, last_seen DESC";
            case SORT_RECENT:
            default:
                return "last_seen DESC, id DESC";
        }
    }

    /** All scans of one physical card, newest first. */
    public List<CardEntry> getScansForUid(String uid) {
        List<CardEntry> cards = new ArrayList<>();
        if (uid == null || uid.isEmpty()) return cards;
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT *, 1 AS scan_count, " + COL_SCAN_TIME + " AS last_seen FROM " + TABLE +
                        " WHERE " + COL_UID + "=? ORDER BY " + COL_SCAN_TIME + " DESC",
                new String[]{uid});
        while (c.moveToNext()) cards.add(readEntry(c));
        c.close();
        return cards;
    }

    private static CardEntry readEntry(Cursor c) {
        CardEntry entry = new CardEntry();
        entry.id = c.getLong(c.getColumnIndexOrThrow(COL_ID));
        entry.scanTime = c.getLong(c.getColumnIndexOrThrow(COL_SCAN_TIME));
        entry.cardType = c.getString(c.getColumnIndexOrThrow(COL_CARD_TYPE));
        entry.productCode = c.getInt(c.getColumnIndexOrThrow(COL_PRODUCT_CODE));
        entry.productName = c.getString(c.getColumnIndexOrThrow(COL_PRODUCT_NAME));
        entry.rawXml = c.getString(c.getColumnIndexOrThrow(COL_RAW_XML));
        entry.uid = c.getString(c.getColumnIndexOrThrow(COL_UID));
        entry.operatorId = c.getInt(c.getColumnIndexOrThrow(COL_OPERATOR));
        entry.extraData = CardExtrasCodec.decode(
                c.getBlob(c.getColumnIndexOrThrow(COL_EXTRA)));
        int scanCount = c.getColumnIndex("scan_count");
        entry.scanCount = scanCount >= 0 ? c.getInt(scanCount) : 1;
        int lastSeen = c.getColumnIndex("last_seen");
        if (lastSeen >= 0) entry.scanTime = c.getLong(lastSeen);
        return entry;
    }

    /** Renames every scan of a serial, or just the row when it has no serial. */
    public void renameCardOrGroup(CardEntry entry, String newName) {
        if (entry.uid != null && !entry.uid.isEmpty()) {
            getWritableDatabase().execSQL(
                    "UPDATE " + TABLE + " SET " + COL_PRODUCT_NAME + "=? WHERE " + COL_UID + "=?",
                    new Object[]{newName, entry.uid});
        } else {
            renameCard(entry.id, newName);
        }
    }

    /** Deletes every scan of a serial, or just the row when it has no serial. */
    public void deleteCardOrGroup(CardEntry entry) {
        if (entry.uid != null && !entry.uid.isEmpty()) {
            getWritableDatabase().execSQL(
                    "DELETE FROM " + TABLE + " WHERE " + COL_UID + "=?",
                    new Object[]{entry.uid});
        } else {
            deleteCard(entry.id);
        }
    }

    public void renameCard(long id, String newName) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE " + TABLE + " SET " + COL_PRODUCT_NAME + "=? WHERE " + COL_ID + "=?",
                new String[]{newName, String.valueOf(id)});
    }

    public long duplicateCard(long id) {
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.rawQuery("SELECT * FROM " + TABLE + " WHERE " + COL_ID + "=?",
                new String[]{String.valueOf(id)});
        if (!c.moveToFirst()) { c.close(); return -1; }
        String type = c.getString(c.getColumnIndexOrThrow(COL_CARD_TYPE));
        int code = c.getInt(c.getColumnIndexOrThrow(COL_PRODUCT_CODE));
        String name = c.getString(c.getColumnIndexOrThrow(COL_PRODUCT_NAME));
        String xml = c.getString(c.getColumnIndexOrThrow(COL_RAW_XML));
        String uid = c.getString(c.getColumnIndexOrThrow(COL_UID));
        int op = c.getInt(c.getColumnIndexOrThrow(COL_OPERATOR));
        byte[] extras = c.getBlob(c.getColumnIndexOrThrow(COL_EXTRA));
        c.close();

        SQLiteStatement stmt = db.compileStatement(
                "INSERT INTO " + TABLE + " (" +
                COL_SCAN_TIME + "," + COL_CARD_TYPE + "," + COL_PRODUCT_CODE + "," +
                COL_PRODUCT_NAME + "," + COL_RAW_XML + "," + COL_UID + "," + COL_OPERATOR +
                "," + COL_EXTRA + ") VALUES (?,?,?,?,?,?,?,?)");
        stmt.bindLong(1, System.currentTimeMillis());
        stmt.bindString(2, type);
        stmt.bindLong(3, code);
        stmt.bindString(4, name + " (copy)");
        stmt.bindString(5, xml);
        stmt.bindString(6, uid);
        stmt.bindLong(7, op);
        stmt.bindBlob(8, extras == null ? new byte[0] : extras);
        long newId = stmt.executeInsert();
        stmt.close();
        return newId;
    }

    public void deleteCard(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("DELETE FROM " + TABLE + " WHERE " + COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public long importFromJson(String json) {
        try {
            org.json.JSONObject obj = new org.json.JSONObject(json);
            int productCode = 0;
            String type = "OPUS";
            String rawXml = null;

            // Always extract productCode and type
            String pcStr = obj.optString("productCode", "0000");
            if (pcStr.startsWith("0x")) pcStr = pcStr.substring(2);
            try { productCode = Integer.parseInt(pcStr, 16); } catch (Exception e) { productCode = 0; }
            type = obj.optString("type", "OPUS");

            // Use rawXml if available (full round-trip)
            if (obj.has("rawXml")) {
                rawXml = obj.getString("rawXml");
                // Unescape JSON string escaping
                rawXml = rawXml.replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\");
            }

            if (rawXml == null || rawXml.isEmpty()) {
                // Build minimal XML from decoded fields

                StringBuilder xml = new StringBuilder();
                String rootTag = type.equals("OCCASIONNELLE") ? "Mifare" : "Opus";
                xml.append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>");
                xml.append("<").append(rootTag).append(">");

                if (type.equals("OCCASIONNELLE")) {
                    org.json.JSONArray pages = obj.optJSONArray("pages");
                    if (pages != null) {
                        xml.append("<Pages>");
                        for (int i = 0; i < pages.length() && i < 16; i++) {
                            xml.append("<List index=\"").append(i).append("\">")
                               .append(pages.optString(i, "00000000")).append("</List>");
                        }
                        xml.append("</Pages>");
                    }
                } else {
                    xml.append("<ID>0000000000000000000000000000000000000000000000000000000000000000</ID>");
                    xml.append("<Expiration>0000000000000000000000000000000000000000000000000000000000000000</Expiration>");
                }
                xml.append("</").append(rootTag).append(">");
                rawXml = xml.toString();
            }

            SQLiteDatabase db = getWritableDatabase();
            SQLiteStatement stmt = db.compileStatement(
                    "INSERT INTO " + TABLE + " (" +
                    COL_SCAN_TIME + "," + COL_CARD_TYPE + "," + COL_PRODUCT_CODE + "," +
                    COL_PRODUCT_NAME + "," + COL_RAW_XML + "," + COL_UID + "," + COL_OPERATOR +
                    "," + COL_EXTRA + ") VALUES (?,?,?,?,?,?,?,?)");
            long scanTime = obj.optLong("scanTime", System.currentTimeMillis());
            stmt.bindLong(1, scanTime);
            stmt.bindString(2, type);
            stmt.bindLong(3, productCode);
            String name = obj.optString("name", "");
            if (name.isEmpty()) {
                name = "Imported (" + String.format("%04X", productCode) + ")";
            }
            stmt.bindString(4, name);
            stmt.bindString(5, rawXml);
            stmt.bindString(6, obj.optString("uid", ""));
            stmt.bindLong(7, obj.optInt("operator", 0));
            stmt.bindBlob(8, CardExtrasCodec.encode(extrasFromJson(obj)));
            long id = stmt.executeInsert();
            stmt.close();
            return id;
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * Rebuilds Card.extraData from the {@code atlas} object in an exported
     * JSON card. Old exports have no atlas object, which is fine.
     */
    private static Map<String, byte[]> extrasFromJson(org.json.JSONObject obj) {
        Map<String, byte[]> extras = new HashMap<>();
        org.json.JSONObject atlas = obj.optJSONObject("atlas");
        if (atlas == null) return extras;
        java.util.Iterator<String> fields = atlas.keys();
        while (fields.hasNext()) {
            String field = fields.next();
            String value = atlas.optString(field, null);
            if (value == null) continue;
            String key = field.startsWith("_") ? field : "_" + field;
            if (isTextExtra(key)) {
                extras.put(key, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } else {
                byte[] hex = hexOrNull(value);
                extras.put(key, hex != null ? hex
                        : value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }
        return extras;
    }

    private static boolean isTextExtra(String key) {
        switch (key) {
            case "_sv_get_sw":
            case "_sv_get_mode":
            case "_card_tech":
            case "_tech":
            case "_tag_description":
            case "_read_rule_read":
            case "_enum_summary":
            case "_enum_report":
            case "_enum_files":
            case "_enum_mode":
            case "_enum_discovery":
            case "_enum_probes":
            case "_found_files":
            case "_page3_ticket_bitmap":
                return true;
            default:
                return false;
        }
    }

    private static byte[] hexOrNull(String value) {
        if (value == null || (value.length() & 1) != 0) return null;
        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < value.length(); i += 2) {
            int hi = Character.digit(value.charAt(i), 16);
            int lo = Character.digit(value.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static class CardEntry {
        public long id;
        public long scanTime;
        public String cardType;
        public int productCode;
        public String productName;
        public String rawXml;
        public String uid;
        public int operatorId;
        public int scanCount = 1;
        public Map<String, byte[]> extraData = new HashMap<>();

        public String getDisplayName() {
            if (productName != null && !productName.equals("Unknown")) {
                return productName;
            }
            if (productCode != 0) {
                return "Code 0x" + String.format("%04X", productCode);
            }
            return cardType;
        }
    }
}