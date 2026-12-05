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
    private static final int DB_VERSION = 7;

    /** Exposed so the launcher can re-decode after a schema change. */
    public static final int SCHEMA_VERSION = DB_VERSION;

    private static final String TABLE_FOLDERS = "folders";
    private static final String TABLE_TAGS = "tags";
    private static final String TABLE_CARD_TAGS = "card_tags";

    /** Sort orders for {@link #queryCards}. */
    public static final int SORT_RECENT = 0;
    public static final int SORT_OLDEST = 1;
    public static final int SORT_NAME = 2;
    public static final int SORT_SCANS = 3;

    /** Folder filters for {@link #queryCards}. */
    public static final int FOLDER_ALL = -2;
    public static final int FOLDER_UNFILED = 0;

    /** Smart filters (also used as folder filters). */
    public static final long SMART_STALE = -3;
    public static final long SMART_UNKNOWN = -4;
    public static final long SMART_MULTI = -5;

    /** Tag filter: no tag restriction. */
    public static final long TAG_ALL = -2;

    private static final String TABLE = "scanned_cards";
    private static final String COL_ID = "id";
    private static final String COL_SCAN_TIME = "scan_time";
    private static final String COL_CARD_TYPE = "card_type";
    private static final String COL_PRODUCT_CODE = "product_code";
    private static final String COL_PRODUCT_NAME = "product_name";
    private static final String COL_PRODUCT_SUMMARY = "product_summary";
    private static final String COL_LABEL = "label";
    private static final String COL_RAW_XML = "raw_xml";
    private static final String COL_UID = "uid";
    private static final String COL_OPERATOR = "operator_id";
    private static final String COL_EXTRA = "extra_data";
    private static final String COL_FOLDER_ID = "folder_id";
    private static final String COL_CONTRACT_COUNT = "contract_count";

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
                COL_PRODUCT_SUMMARY + " TEXT," +
                COL_LABEL + " TEXT," +
                COL_RAW_XML + " TEXT," +
                COL_UID + " TEXT," +
                COL_OPERATOR + " INTEGER DEFAULT 0," +
                COL_EXTRA + " BLOB," +
                COL_FOLDER_ID + " INTEGER DEFAULT NULL," +
                COL_CONTRACT_COUNT + " INTEGER DEFAULT 0)");
        createFolderTable(db);
        createTagTables(db);
        createIndexes(db);
    }

    private static void createTagTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_TAGS + " (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_CARD_TAGS + " (" +
                "uid TEXT NOT NULL," +
                "tag_id INTEGER NOT NULL," +
                "PRIMARY KEY(uid, tag_id))");
    }

    private static void createFolderTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_FOLDERS + " (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL," +
                "sort_order INTEGER DEFAULT 0," +
                "created_at INTEGER NOT NULL)");
    }

    private static void createIndexes(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scanned_uid ON " + TABLE + "(" + COL_UID + ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scanned_time ON " + TABLE + "(" + COL_SCAN_TIME + ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_scanned_folder ON " + TABLE + "(" + COL_FOLDER_ID + ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_card_tags_tag ON " + TABLE_CARD_TAGS + "(tag_id)");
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
        // Version 4 separates the user's display name (label) from the
        // decoded product name, so re-decoding can refresh the product
        // without overwriting a rename.
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN " + COL_LABEL + " TEXT");
        }
        // Version 5 stores a product summary separate from the card name.
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN " + COL_PRODUCT_SUMMARY + " TEXT");
        }
        // Version 6 adds folders and a per-card folder assignment.
        if (oldVersion < 6) {
            createFolderTable(db);
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN " + COL_FOLDER_ID +
                    " INTEGER DEFAULT NULL");
        }
        // Version 7 adds tags and a contract count for smart filters.
        if (oldVersion < 7) {
            createTagTables(db);
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN " + COL_CONTRACT_COUNT +
                    " INTEGER DEFAULT 0");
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
        String productSummary = productSummary(card);
        int contractCount = card.getContract() != null ? card.getContract().size() : 0;

        SQLiteStatement stmt = db.compileStatement(
                "INSERT INTO " + TABLE + " (" +
                COL_SCAN_TIME + "," + COL_CARD_TYPE + "," + COL_PRODUCT_CODE + "," +
                COL_PRODUCT_NAME + "," + COL_PRODUCT_SUMMARY + "," + COL_RAW_XML + "," +
                COL_UID + "," + COL_OPERATOR + "," + COL_CONTRACT_COUNT + "," + COL_EXTRA +
                ") VALUES (?,?,?,?,?,?,?,?,?,?)");

        stmt.bindLong(1, System.currentTimeMillis());
        stmt.bindString(2, type);
        stmt.bindLong(3, productCode);
        stmt.bindString(4, productName);
        if (productSummary == null || productSummary.isEmpty()) {
            stmt.bindNull(5);
        } else {
            stmt.bindString(5, productSummary);
        }
        stmt.bindString(6, rawXml);
        stmt.bindString(7, uid);
        stmt.bindLong(8, operatorId);
        stmt.bindLong(9, contractCount);
        stmt.bindBlob(10, CardExtrasCodec.encode(card.getExtraData()));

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
            entry.productSummary = c.getString(c.getColumnIndexOrThrow(COL_PRODUCT_SUMMARY));
            entry.label = c.getString(c.getColumnIndexOrThrow(COL_LABEL));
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
    public List<CardEntry> queryCards(String search, int sort, boolean groupByUid, long folderFilter) {
        return queryCards(search, sort, groupByUid, folderFilter, TAG_ALL, 0, 0);
    }

    public List<CardEntry> queryCards(String search, int sort, boolean groupByUid,
                                      long folderFilter, long tagFilter, int limit, int offset) {
        String term = search == null ? "" : search.trim();
        boolean hasTerm = !term.isEmpty();
        String like = "%" + term + "%";

        String tagNames = "(SELECT group_concat(t.name, ', ') FROM " + TABLE_CARD_TAGS + " ct"
                + " JOIN " + TABLE_TAGS + " t ON t.id = ct.tag_id"
                + " WHERE ct.uid = s." + COL_UID + ") AS tag_names";

        String inner;
        if (groupByUid) {
            inner = "SELECT s.*, f.name AS folder_name, " + tagNames + ","
                    + " (SELECT COUNT(*) FROM " + TABLE + " x WHERE x." + COL_UID + " = s." + COL_UID + ") AS scan_count,"
                    + " s." + COL_SCAN_TIME + " AS last_seen"
                    + " FROM " + TABLE + " s LEFT JOIN " + TABLE_FOLDERS + " f ON f.id = s." + COL_FOLDER_ID
                    + " WHERE s." + COL_UID + " IS NOT NULL AND s." + COL_UID + " <> ''"
                    + "   AND s." + COL_ID + " = (SELECT x." + COL_ID + " FROM " + TABLE + " x"
                    + "        WHERE x." + COL_UID + " = s." + COL_UID
                    + "        ORDER BY x." + COL_SCAN_TIME + " DESC, x." + COL_ID + " DESC LIMIT 1)"
                    + " UNION ALL "
                    + " SELECT s.*, f.name AS folder_name, " + tagNames + ", 1 AS scan_count,"
                    + " s." + COL_SCAN_TIME + " AS last_seen"
                    + " FROM " + TABLE + " s LEFT JOIN " + TABLE_FOLDERS + " f ON f.id = s." + COL_FOLDER_ID
                    + " WHERE s." + COL_UID + " IS NULL OR s." + COL_UID + " = ''";
        } else {
            inner = "SELECT s.*, f.name AS folder_name, " + tagNames + ", 1 AS scan_count,"
                    + " s." + COL_SCAN_TIME + " AS last_seen"
                    + " FROM " + TABLE + " s LEFT JOIN " + TABLE_FOLDERS + " f ON f.id = s." + COL_FOLDER_ID;
        }

        StringBuilder sql = new StringBuilder("SELECT * FROM (").append(inner).append(")");
        List<String> args = new ArrayList<>();
        List<String> clauses = new ArrayList<>();
        if (hasTerm) {
            clauses.add("(" + COL_PRODUCT_NAME + " LIKE ? COLLATE NOCASE"
                    + " OR " + COL_PRODUCT_SUMMARY + " LIKE ? COLLATE NOCASE"
                    + " OR " + COL_LABEL + " LIKE ? COLLATE NOCASE"
                    + " OR " + COL_UID + " LIKE ? COLLATE NOCASE"
                    + " OR " + COL_CARD_TYPE + " LIKE ? COLLATE NOCASE"
                    + " OR folder_name LIKE ? COLLATE NOCASE"
                    + " OR tag_names LIKE ? COLLATE NOCASE"
                    + " OR printf('%04X', " + COL_PRODUCT_CODE + ") LIKE ? COLLATE NOCASE)");
            for (int i = 0; i < 8; i++) args.add(like);
        }
        if (folderFilter == FOLDER_UNFILED) {
            clauses.add(COL_FOLDER_ID + " IS NULL");
        } else if (folderFilter == SMART_STALE) {
            clauses.add("last_seen < ?");
            args.add(String.valueOf(System.currentTimeMillis()
                    - 90L * 24 * 60 * 60 * 1000));
        } else if (folderFilter == SMART_UNKNOWN) {
            clauses.add("(" + COL_PRODUCT_NAME + " IS NULL OR " + COL_PRODUCT_NAME
                    + " LIKE 'Unknown%')");
        } else if (folderFilter == SMART_MULTI) {
            clauses.add(COL_CONTRACT_COUNT + " > 1");
        } else if (folderFilter > 0) {
            clauses.add(COL_FOLDER_ID + " = ?");
            args.add(String.valueOf(folderFilter));
        }
        if (tagFilter > 0) {
            clauses.add(COL_UID + " IN (SELECT uid FROM " + TABLE_CARD_TAGS
                    + " WHERE tag_id = ?)");
            args.add(String.valueOf(tagFilter));
        }
        if (!clauses.isEmpty()) {
            sql.append(" WHERE ");
            for (int i = 0; i < clauses.size(); i++) {
                if (i > 0) sql.append(" AND ");
                sql.append(clauses.get(i));
            }
        }
        sql.append(" ORDER BY ").append(orderBy(sort));
        if (limit > 0) {
            sql.append(" LIMIT ? OFFSET ?");
            args.add(String.valueOf(limit));
            args.add(String.valueOf(offset));
        }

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
                return "COALESCE(NULLIF(label,''), card_type) COLLATE NOCASE ASC, uid ASC, last_seen DESC";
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
                "SELECT s.*, f.name AS folder_name, 1 AS scan_count, s." + COL_SCAN_TIME + " AS last_seen" +
                        " FROM " + TABLE + " s LEFT JOIN " + TABLE_FOLDERS + " f ON f.id = s." + COL_FOLDER_ID +
                        " WHERE s." + COL_UID + "=? ORDER BY s." + COL_SCAN_TIME + " DESC",
                new String[]{uid});
        while (c.moveToNext()) cards.add(readEntry(c));
        c.close();
        return cards;
    }

    /** One stored read, with folder/tag display fields. */
    public CardEntry getCard(long id) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT s.*, f.name AS folder_name,"
                        + " (SELECT group_concat(t.name, ', ') FROM " + TABLE_CARD_TAGS + " ct"
                        + "   JOIN " + TABLE_TAGS + " t ON t.id = ct.tag_id"
                        + "   WHERE ct.uid = s." + COL_UID + ") AS tag_names,"
                        + " 1 AS scan_count, s." + COL_SCAN_TIME + " AS last_seen"
                        + " FROM " + TABLE + " s LEFT JOIN " + TABLE_FOLDERS
                        + " f ON f.id = s." + COL_FOLDER_ID
                        + " WHERE s." + COL_ID + "=?",
                new String[]{String.valueOf(id)});
        CardEntry entry = null;
        if (c.moveToFirst()) entry = readEntry(c);
        c.close();
        return entry;
    }

    private static CardEntry readEntry(Cursor c) {
        CardEntry entry = new CardEntry();
        entry.id = c.getLong(c.getColumnIndexOrThrow(COL_ID));
        entry.scanTime = c.getLong(c.getColumnIndexOrThrow(COL_SCAN_TIME));
        entry.cardType = c.getString(c.getColumnIndexOrThrow(COL_CARD_TYPE));
        entry.productCode = c.getInt(c.getColumnIndexOrThrow(COL_PRODUCT_CODE));
        entry.productName = c.getString(c.getColumnIndexOrThrow(COL_PRODUCT_NAME));
        entry.productSummary = c.getString(c.getColumnIndexOrThrow(COL_PRODUCT_SUMMARY));
        entry.label = c.getString(c.getColumnIndexOrThrow(COL_LABEL));
        entry.rawXml = c.getString(c.getColumnIndexOrThrow(COL_RAW_XML));
        entry.uid = c.getString(c.getColumnIndexOrThrow(COL_UID));
        entry.operatorId = c.getInt(c.getColumnIndexOrThrow(COL_OPERATOR));
        entry.contractCount = c.getInt(c.getColumnIndexOrThrow(COL_CONTRACT_COUNT));
        int folderIdIdx = c.getColumnIndex(COL_FOLDER_ID);
        entry.folderId = (folderIdIdx >= 0 && !c.isNull(folderIdIdx))
                ? c.getLong(folderIdIdx) : 0;
        int folderNameIdx = c.getColumnIndex("folder_name");
        entry.folderName = folderNameIdx >= 0 ? c.getString(folderNameIdx) : null;
        int tagNamesIdx = c.getColumnIndex("tag_names");
        entry.tagNames = tagNamesIdx >= 0 ? c.getString(tagNamesIdx) : null;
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
            renameUidGroup(entry.uid, newName);
        } else {
            renameCard(entry.id, newName);
        }
    }

    /** Renames every scan of one physical card. */
    public void renameUidGroup(String uid, String newName) {
        if (uid == null || uid.isEmpty()) return;
        getWritableDatabase().execSQL(
                "UPDATE " + TABLE + " SET " + COL_LABEL + "=? WHERE " + COL_UID + "=?",
                new Object[]{newName, uid});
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
        db.execSQL("UPDATE " + TABLE + " SET " + COL_LABEL + "=? WHERE " + COL_ID + "=?",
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
        String summary = c.getString(c.getColumnIndexOrThrow(COL_PRODUCT_SUMMARY));
        String label = c.getString(c.getColumnIndexOrThrow(COL_LABEL));
        String xml = c.getString(c.getColumnIndexOrThrow(COL_RAW_XML));
        String uid = c.getString(c.getColumnIndexOrThrow(COL_UID));
        int op = c.getInt(c.getColumnIndexOrThrow(COL_OPERATOR));
        int contractCount = c.getInt(c.getColumnIndexOrThrow(COL_CONTRACT_COUNT));
        byte[] extras = c.getBlob(c.getColumnIndexOrThrow(COL_EXTRA));
        int folderIdx = c.getColumnIndexOrThrow(COL_FOLDER_ID);
        long folderId = c.isNull(folderIdx) ? 0 : c.getLong(folderIdx);
        c.close();

        SQLiteStatement stmt = db.compileStatement(
                "INSERT INTO " + TABLE + " (" +
                COL_SCAN_TIME + "," + COL_CARD_TYPE + "," + COL_PRODUCT_CODE + "," +
                COL_PRODUCT_NAME + "," + COL_PRODUCT_SUMMARY + "," + COL_LABEL + "," +
                COL_RAW_XML + "," + COL_UID + "," + COL_OPERATOR + "," +
                COL_CONTRACT_COUNT + "," + COL_EXTRA + "," + COL_FOLDER_ID +
                ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?)");
        stmt.bindLong(1, System.currentTimeMillis());
        stmt.bindString(2, type);
        stmt.bindLong(3, code);
        stmt.bindString(4, name);
        if (summary == null || summary.isEmpty()) stmt.bindNull(5); else stmt.bindString(5, summary);
        String copyLabel = (label == null || label.isEmpty()) ? name : label;
        stmt.bindString(6, copyLabel + " (copy)");
        stmt.bindString(7, xml);
        stmt.bindString(8, uid);
        stmt.bindLong(9, op);
        stmt.bindLong(10, contractCount);
        stmt.bindBlob(11, extras == null ? new byte[0] : extras);
        if (folderId == 0) stmt.bindNull(12); else stmt.bindLong(12, folderId);
        long newId = stmt.executeInsert();
        stmt.close();
        return newId;
    }

    public void deleteCard(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("DELETE FROM " + TABLE + " WHERE " + COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    // ------------------------------------------------------------------
    // Folders
    // ------------------------------------------------------------------

    public static final class Folder {
        public final long id;
        public final String name;

        public Folder(long id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public List<Folder> getFolders() {
        List<Folder> folders = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, name FROM " + TABLE_FOLDERS +
                        " ORDER BY name COLLATE NOCASE ASC", null);
        while (c.moveToNext()) {
            folders.add(new Folder(c.getLong(0), c.getString(1)));
        }
        c.close();
        return folders;
    }

    public long createFolder(String name) {
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("name", name);
        values.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert(TABLE_FOLDERS, null, values);
    }

    public void renameFolder(long id, String name) {
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("name", name);
        getWritableDatabase().update(TABLE_FOLDERS, values, "id=?",
                new String[]{String.valueOf(id)});
    }

    /** Deletes a folder and moves its cards back to unfiled. */
    public void deleteFolder(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("UPDATE " + TABLE + " SET " + COL_FOLDER_ID + "=NULL WHERE " +
                    COL_FOLDER_ID + "=?", new Object[]{id});
            db.execSQL("DELETE FROM " + TABLE_FOLDERS + " WHERE id=?", new Object[]{id});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Moves cards to a folder (0 = unfiled); a serial moves as one card. */
    public void moveCards(List<CardEntry> entries, long folderId) {
        SQLiteDatabase db = getWritableDatabase();
        Object target = folderId == FOLDER_UNFILED ? null : folderId;
        db.beginTransaction();
        try {
            for (CardEntry entry : entries) {
                if (entry.uid != null && !entry.uid.isEmpty()) {
                    db.execSQL("UPDATE " + TABLE + " SET " + COL_FOLDER_ID + "=? WHERE " +
                            COL_UID + "=?", new Object[]{target, entry.uid});
                } else {
                    db.execSQL("UPDATE " + TABLE + " SET " + COL_FOLDER_ID + "=? WHERE " +
                            COL_ID + "=?", new Object[]{target, entry.id});
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Deletes cards; a serial deletes every scan of that physical card. */
    public void deleteCards(List<CardEntry> entries) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (CardEntry entry : entries) {
                if (entry.uid != null && !entry.uid.isEmpty()) {
                    db.execSQL("DELETE FROM " + TABLE + " WHERE " + COL_UID + "=?",
                            new Object[]{entry.uid});
                } else {
                    db.execSQL("DELETE FROM " + TABLE + " WHERE " + COL_ID + "=?",
                            new Object[]{entry.id});
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ------------------------------------------------------------------
    // Tags
    // ------------------------------------------------------------------

    public static final class Tag {
        public final long id;
        public final String name;

        public Tag(long id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** Folder and tag names for a serial, used when exporting a card. */
    public static final class Organization {
        public final String folderName;
        public final List<String> tagNames;

        public Organization(String folderName, List<String> tagNames) {
            this.folderName = folderName;
            this.tagNames = tagNames;
        }
    }

    public List<Tag> getTags() {
        List<Tag> tags = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, name FROM " + TABLE_TAGS +
                        " ORDER BY name COLLATE NOCASE ASC", null);
        while (c.moveToNext()) tags.add(new Tag(c.getLong(0), c.getString(1)));
        c.close();
        return tags;
    }

    public long createTag(String name) {
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("name", name);
        return getWritableDatabase().insert(TABLE_TAGS, null, values);
    }

    public void renameTag(long id, String name) {
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("name", name);
        getWritableDatabase().update(TABLE_TAGS, values, "id=?",
                new String[]{String.valueOf(id)});
    }

    public void deleteTag(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_CARD_TAGS, "tag_id=?", new String[]{String.valueOf(id)});
            db.delete(TABLE_TAGS, "id=?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Finds a folder by name, creating it when importing a new name. */
    private long folderIdForName(String name) {
        if (name == null || name.trim().isEmpty()) return 0;
        String trimmed = name.trim();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id FROM " + TABLE_FOLDERS +
                        " WHERE name=? COLLATE NOCASE LIMIT 1",
                new String[]{trimmed});
        long id = 0;
        if (c.moveToFirst()) id = c.getLong(0);
        c.close();
        if (id == 0) id = createFolder(trimmed);
        return id > 0 ? id : 0;
    }

    /** Finds a tag by name, creating it when importing a new name. */
    private long tagIdForName(String name) {
        if (name == null || name.trim().isEmpty()) return 0;
        String trimmed = name.trim();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id FROM " + TABLE_TAGS +
                        " WHERE name=? COLLATE NOCASE LIMIT 1",
                new String[]{trimmed});
        long id = 0;
        if (c.moveToFirst()) id = c.getLong(0);
        c.close();
        if (id == 0) id = createTag(trimmed);
        return id > 0 ? id : 0;
    }

    public List<Long> getCardTagIds(String uid) {
        List<Long> ids = new ArrayList<>();
        if (uid == null || uid.isEmpty()) return ids;
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT tag_id FROM " + TABLE_CARD_TAGS + " WHERE uid=?",
                new String[]{uid});
        while (c.moveToNext()) ids.add(c.getLong(0));
        c.close();
        return ids;
    }

    /** Folder and tag names for a serial, used when exporting a card. */
    public Organization getOrganization(String uid) {
        if (uid == null || uid.isEmpty()) return null;
        String folderName = null;
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT f.name FROM " + TABLE + " s LEFT JOIN " + TABLE_FOLDERS +
                        " f ON f.id = s." + COL_FOLDER_ID +
                        " WHERE s." + COL_UID + "=? ORDER BY s." + COL_SCAN_TIME +
                        " DESC LIMIT 1",
                new String[]{uid});
        if (c.moveToFirst() && !c.isNull(0)) folderName = c.getString(0);
        c.close();

        List<String> tagNames = new ArrayList<>();
        Cursor t = getReadableDatabase().rawQuery(
                "SELECT t.name FROM " + TABLE_CARD_TAGS + " ct JOIN " + TABLE_TAGS +
                        " t ON t.id = ct.tag_id WHERE ct.uid=? ORDER BY t.name COLLATE NOCASE",
                new String[]{uid});
        while (t.moveToNext()) tagNames.add(t.getString(0));
        t.close();
        return new Organization(folderName, tagNames);
    }

    public void setCardTags(String uid, List<Long> tagIds) {
        if (uid == null || uid.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_CARD_TAGS, "uid=?", new String[]{uid});
            for (Long tagId : tagIds) {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put("uid", uid);
                values.put("tag_id", tagId);
                db.insert(TABLE_CARD_TAGS, null, values);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /**
     * Removes older scans that are byte-identical to a newer scan of the same
     * serial, keeping the newest copy of each state.
     */
    public int cleanDuplicates() {
        SQLiteDatabase db = getWritableDatabase();
        int deleted = 0;
        db.beginTransaction();
        try {
            Cursor c = db.rawQuery(
                    "SELECT " + COL_UID + "," + COL_RAW_XML + ",MAX(" + COL_ID + ") AS keep_id"
                            + " FROM " + TABLE
                            + " WHERE " + COL_UID + " IS NOT NULL AND " + COL_UID + " <> ''"
                            + " GROUP BY " + COL_UID + "," + COL_RAW_XML
                            + " HAVING COUNT(*) > 1", null);
            List<Object[]> groups = new ArrayList<>();
            while (c.moveToNext()) {
                groups.add(new Object[]{c.getString(0), c.getString(1), c.getLong(2)});
            }
            c.close();
            for (Object[] group : groups) {
                deleted += db.delete(TABLE,
                        COL_UID + "=? AND " + COL_RAW_XML + " IS ? AND " + COL_ID + "<>?",
                        new String[]{(String) group[0], (String) group[1],
                                String.valueOf((Long) group[2])});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return deleted;
    }

    public long importFromJson(String json) {
        try {
            org.json.JSONObject obj = new org.json.JSONObject(json);
            String type = obj.optString("type", "OPUS");
            String rawXml = null;
            boolean synthesized = false;

            if (obj.has("rawXml")) {
                rawXml = obj.getString("rawXml");
                // Unescape JSON string escaping
                rawXml = rawXml.replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\");
            }
            if (rawXml == null || rawXml.isEmpty()) {
                rawXml = minimalXml(type, obj);
                synthesized = true;
            }

            // Re-decode the stored card with the current decoder instead of
            // trusting the fields from the old app's export. A synthesized
            // placeholder has no real card data, so it is not decoded.
            Card decoded = synthesized ? null : Card.fromRawSerialize(rawXml);
            int productCode = 0;
            String productName = null;
            int operatorId = 0;
            String uid = "";
            if (decoded != null) {
                if (decoded.getContract() != null && !decoded.getContract().isEmpty()) {
                    Contract contract = decoded.getContract().get(0);
                    productCode = contract.getProductLookupCode();
                    productName = contract.getProductName();
                    operatorId = contract.getOperatorId();
                } else {
                    productCode = decoded.getProductCode();
                }
                uid = serialFor(decoded);
            }
            if (productCode == 0) {
                String pcStr = obj.optString("productCode", "0000");
                if (pcStr.startsWith("0x")) pcStr = pcStr.substring(2);
                try { productCode = Integer.parseInt(pcStr, 16); } catch (Exception ignored) { }
            }
            if (uid.isEmpty()) {
                uid = serialFromJson(obj, type);
            }

            String jsonName = obj.optString("name", "");
            String label = obj.optString("label", "");
            if (label.isEmpty() && !jsonName.isEmpty() && isCustomName(jsonName, productName)) {
                label = jsonName;
            }
            if (productName == null || productName.isEmpty()) {
                productName = jsonName.isEmpty()
                        ? "Imported (" + String.format("%04X", productCode) + ")"
                        : jsonName;
            }

            Map<String, byte[]> extras = extrasFromJson(obj);
            if (synthesized) {
                extras.put("_import_placeholder", new byte[]{1});
            }
            byte[] uidBytes = uidBytes(uid);
            if (uidBytes != null && !extras.containsKey("_uid")) {
                extras.put("_uid", uidBytes);
            }

            String summary = decoded != null ? productSummary(decoded) : productName;
            int contractCount = decoded != null && decoded.getContract() != null
                    ? decoded.getContract().size() : 0;
            String folderName = obj.optString("folder", "");
            long folderId = folderIdForName(folderName);
            org.json.JSONArray tagArray = obj.optJSONArray("tags");

            SQLiteDatabase db = getWritableDatabase();
            SQLiteStatement stmt = db.compileStatement(
                    "INSERT INTO " + TABLE + " (" +
                    COL_SCAN_TIME + "," + COL_CARD_TYPE + "," + COL_PRODUCT_CODE + "," +
                    COL_PRODUCT_NAME + "," + COL_PRODUCT_SUMMARY + "," + COL_LABEL + "," +
                    COL_RAW_XML + "," + COL_UID + "," + COL_OPERATOR + "," +
                    COL_CONTRACT_COUNT + "," + COL_EXTRA + "," + COL_FOLDER_ID +
                    ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?)");
            stmt.bindLong(1, obj.optLong("scanTime", System.currentTimeMillis()));
            stmt.bindString(2, type);
            stmt.bindLong(3, productCode);
            stmt.bindString(4, productName);
            if (summary == null || summary.isEmpty()) stmt.bindNull(5); else stmt.bindString(5, summary);
            if (label == null || label.isEmpty()) {
                stmt.bindNull(6);
            } else {
                stmt.bindString(6, label);
            }
            stmt.bindString(7, rawXml);
            stmt.bindString(8, uid);
            stmt.bindLong(9, operatorId != 0 ? operatorId : obj.optInt("operator", 0));
            stmt.bindLong(10, contractCount);
            stmt.bindBlob(11, CardExtrasCodec.encode(extras));
            if (folderId > 0) stmt.bindLong(12, folderId); else stmt.bindNull(12);
            long id = stmt.executeInsert();
            stmt.close();

            if (tagArray != null && uid != null && !uid.isEmpty()) {
                List<Long> tagIds = new ArrayList<>();
                for (int i = 0; i < tagArray.length(); i++) {
                    String tagName = tagArray.optString(i, "").trim();
                    if (tagName.isEmpty()) continue;
                    long tagId = tagIdForName(tagName);
                    if (tagId > 0) tagIds.add(tagId);
                }
                setCardTags(uid, tagIds);
            }
            return id;
        } catch (Exception e) {
            FileLog.e("CardDatabase", "importFromJson failed: " + e, e);
            return -1;
        }
    }

    /** Builds a placeholder XML when an old export has no raw card data. */
    private static String minimalXml(String type, org.json.JSONObject obj) {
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
        return xml.toString();
    }

    /** Normalizes an exported {@code uid}/{@code uidHex}/{@code _uid} to TYPE:HEX. */
    private static String serialFromJson(org.json.JSONObject obj, String type) {
        String hex = obj.optString("uidHex", "");
        if (hex.isEmpty()) hex = obj.optString("uid", "");
        if (hex.isEmpty()) {
            org.json.JSONObject atlas = obj.optJSONObject("atlas");
            if (atlas != null) {
                hex = atlas.optString("_uid", atlas.optString("uid", ""));
            }
        }
        hex = hex.replace(":", "").replace(" ", "").trim().toUpperCase(java.util.Locale.US);
        if (hex.isEmpty()) return "";
        String prefix = (type == null || type.isEmpty()) ? "CARD" : type;
        return prefix + ":" + hex;
    }

    private static byte[] uidBytes(String uid) {
        if (uid == null || uid.isEmpty()) return null;
        int colon = uid.indexOf(':');
        String hex = colon >= 0 ? uid.substring(colon + 1) : uid;
        return hexOrNull(hex);
    }

    /**
     * Re-decodes every stored card with the current decoder, refreshing the
     * product code/name, operator and serial while keeping the user's label.
     *
     * <p>Runs after an app update (see {@code CardHistoryActivity}). Rows whose
     * stored name differs from the new decode are treated as user renames and
     * moved to {@code label} the first time.
     *
     * @return number of rows processed
     */
    public int redecodeAll() {
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.rawQuery(
                "SELECT " + COL_ID + "," + COL_RAW_XML + "," + COL_PRODUCT_NAME + "," +
                        COL_LABEL + "," + COL_UID + "," + COL_EXTRA + " FROM " + TABLE, null);
        List<Object[]> rows = new ArrayList<>();
        while (c.moveToNext()) {
            rows.add(new Object[]{
                    c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                    c.getBlob(5)
            });
        }
        c.close();

        int updated = 0;
        db.beginTransaction();
        try {
            for (Object[] row : rows) {
                long id = (Long) row[0];
                String rawXml = (String) row[1];
                String storedName = (String) row[2];
                String label = (String) row[3];
                String oldUid = (String) row[4];
                if (rawXml == null || rawXml.isEmpty()) continue;
                Map<String, byte[]> extras = CardExtrasCodec.decode((byte[]) row[5]);
                if (extras.containsKey("_import_placeholder")) continue;

                Card card;
                try {
                    card = Card.fromRawSerialize(rawXml);
                } catch (Exception e) {
                    card = null;
                }
                if (card == null) continue;

                String decodedName = decodedProductName(card);
                int productCode = decodedProductCode(card);
                int operatorId = decodedOperatorId(card);
                String uid = serialFor(card);
                if (uid.isEmpty()) uid = oldUid;

                String newLabel = label;
                if (newLabel == null || newLabel.isEmpty()) {
                    if (isCustomName(storedName, decodedName)) {
                        newLabel = storedName;
                    }
                } else if (!isCustomName(newLabel, decodedName)) {
                    // A product or default name must not survive as a card name.
                    newLabel = null;
                }

                android.content.ContentValues values = new android.content.ContentValues();
                values.put(COL_PRODUCT_CODE, productCode);
                if (decodedName != null && !decodedName.isEmpty()) {
                    values.put(COL_PRODUCT_NAME, decodedName);
                }
                values.put(COL_PRODUCT_SUMMARY, productSummary(card));
                values.put(COL_CONTRACT_COUNT,
                        card.getContract() != null ? card.getContract().size() : 0);
                values.put(COL_OPERATOR, operatorId);
                if (uid != null && !uid.isEmpty()) {
                    values.put(COL_UID, uid);
                }
                if (newLabel == null || newLabel.isEmpty()) {
                    values.putNull(COL_LABEL);
                } else {
                    values.put(COL_LABEL, newLabel);
                }
                db.update(TABLE, values, COL_ID + "=?", new String[]{String.valueOf(id)});
                updated++;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return updated;
    }

    private static String decodedProductName(Card card) {
        if (card.getContract() != null && !card.getContract().isEmpty()) {
            return card.getContract().get(0).getProductName();
        }
        return null;
    }

    private static int decodedProductCode(Card card) {
        if (card.getContract() != null && !card.getContract().isEmpty()) {
            return card.getContract().get(0).getProductLookupCode();
        }
        return card.getProductCode();
    }

    private static int decodedOperatorId(Card card) {
        if (card.getContract() != null && !card.getContract().isEmpty()) {
            return card.getContract().get(0).getOperatorId();
        }
        return 0;
    }

    /** Short product line for a card: one name, or "first + N more". */
    private static String productSummary(Card card) {
        if (card.getContract() == null || card.getContract().isEmpty()) return "";
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        for (Contract contract : card.getContract()) {
            String name = contract.getProductName();
            if (name != null && !name.isEmpty() && !name.startsWith("Unknown")) {
                names.add(name);
            }
        }
        if (names.isEmpty()) return "";
        java.util.Iterator<String> it = names.iterator();
        String first = it.next();
        return names.size() == 1 ? first : first + " + " + (names.size() - 1) + " more";
    }

    /** True when a stored name is not a known product name. */
    private static boolean isCustomName(String stored, String decoded) {
        if (stored == null || stored.isEmpty()) return false;
        if (stored.equals(decoded)) return false;
        if (stored.startsWith("Unknown")) return false;
        if (stored.startsWith("Imported (")) return false;
        if (stored.startsWith("Code 0x")) return false;
        String lower = stored.toLowerCase(java.util.Locale.US);
        if (lower.startsWith("opus card") || lower.startsWith("occasional card")
                || lower.equals("card")) {
            return false;
        }
        AtlasProductMap map = Contract.getProductMap();
        if (map != null && map.knowsProductName(stored)) return false;
        return true;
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
            String key = AtlasRawKeys.importKey(field);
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
            case "_apdu_log":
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
        public String productSummary;
        public String label;
        public String rawXml;
        public String uid;
        public int operatorId;
        public long folderId;
        public String folderName;
        public int contractCount;
        public String tagNames;
        public int scanCount = 1;
        public Map<String, byte[]> extraData = new HashMap<>();

        public String getDisplayName() {
            if (label != null && !label.isEmpty()) {
                return label;
            }
            String typeName = "OPUS".equals(cardType) ? "OPUS card"
                    : "OCCASIONNELLE".equals(cardType) ? "Occasional card" : "Card";
            String serial = shortSerial(uid);
            return serial.isEmpty() ? typeName : typeName + " " + serial;
        }

        private static String shortSerial(String uid) {
            if (uid == null || uid.isEmpty()) return "";
            int colon = uid.indexOf(':');
            String hex = colon >= 0 ? uid.substring(colon + 1) : uid;
            return hex.length() > 8 ? hex.substring(0, 8) : hex;
        }
    }
}