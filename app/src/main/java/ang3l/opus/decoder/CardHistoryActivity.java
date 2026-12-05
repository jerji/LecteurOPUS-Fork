package ang3l.opus.decoder;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.NfcA;
import android.nfc.tech.NfcB;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import androidx.appcompat.app.AppCompatActivity;

public class CardHistoryActivity extends AppCompatActivity {

    private static final String TAG = "CardHistory";
    private ListView cardList;
    private TextView emptyText;
    private TextView cardCount;
    private CardDatabase db;
    private CardAdapter adapter;
    private boolean scanning = false;
    private android.app.AlertDialog scanDialog;
    private androidx.activity.result.ActivityResultLauncher<String> saveJsonLauncher;
    private EditText searchInput;
    private Button sortButton;
    private Button groupButton;
    private Button foldersButton;
    private Spinner folderSpinner;
    private Button tagsButton;
    private boolean updatingFolderSpinner;
    private final List<Long> folderFilterIds = new ArrayList<>();
    private int sortMode = CardDatabase.SORT_RECENT;
    private boolean groupByUid = false;
    private long folderFilter = CardDatabase.FOLDER_ALL;
    private long tagFilter = CardDatabase.TAG_ALL;
    private static final int PAGE_SIZE = 200;
    private boolean hasMore;
    private boolean loadingMore;
    private final android.os.Handler searchHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable searchRunnable = this::refreshList;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_card_history);
        if (savedInstanceState != null) {
            sortMode = savedInstanceState.getInt("sortMode", CardDatabase.SORT_RECENT);
            groupByUid = savedInstanceState.getBoolean("groupByUid", false);
            folderFilter = savedInstanceState.getLong("folderFilter", CardDatabase.FOLDER_ALL);
            tagFilter = savedInstanceState.getLong("tagFilter", CardDatabase.TAG_ALL);
        }
        saveJsonLauncher = registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
                uri -> writePendingExport(uri));

        // Load product codes from XML
        Contract.loadProductCodes(this);

        db = CardDatabase.getInstance(this);
        // Initialize file logging
        FileLog.init(this);
        maybeRedeodeAfterUpdate();

        cardList = findViewById(R.id.cardList);
        emptyText = findViewById(R.id.emptyText);
        cardCount = findViewById(R.id.cardCount);
        Button scanButton = findViewById(R.id.scanButton);
        Button importButton = findViewById(R.id.importButton);

        scanButton.setOnClickListener(v -> startScan(false));
        scanButton.setOnLongClickListener(v -> {
            startScan(true);
            return true;
        });
        importButton.setOnClickListener(v -> showImportDialog());

        Button exportAllButton = findViewById(R.id.exportAllButton);
        exportAllButton.setOnClickListener(v -> showExportAllDialog());

        searchInput = findViewById(R.id.searchInput);
        sortButton = findViewById(R.id.sortButton);
        groupButton = findViewById(R.id.groupButton);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                searchHandler.removeCallbacks(searchRunnable);
                searchHandler.postDelayed(searchRunnable, 250);
            }
        });
        if (savedInstanceState != null) {
            searchInput.setText(savedInstanceState.getString("search", ""));
        }
        sortButton.setOnClickListener(v -> showSortDialog());
        groupButton.setOnClickListener(v -> {
            groupByUid = !groupByUid;
            updateControls();
            refreshList();
        });
        foldersButton = findViewById(R.id.foldersButton);
        folderSpinner = findViewById(R.id.folderSpinner);
        tagsButton = findViewById(R.id.tagsButton);
        foldersButton.setOnClickListener(v -> showFolderManager());
        tagsButton.setOnClickListener(v -> showTagFilterDialog());
        folderSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (updatingFolderSpinner || position < 0 || position >= folderFilterIds.size()) {
                    return;
                }
                folderFilter = folderFilterIds.get(position);
                refreshList();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        updateControls();
        refreshFolderSpinner();
        setupMultiSelect();
        cardList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem,
                                 int visibleItemCount, int totalItemCount) {
                if (totalItemCount > 0
                        && firstVisibleItem + visibleItemCount >= totalItemCount - 5) {
                    loadMore();
                }
            }
        });

        cardList.setOnItemClickListener((parent, view, position, id) -> {
            CardDatabase.CardEntry entry = (CardDatabase.CardEntry) adapter.getItem(position);
            if (groupByUid && entry.uid != null && !entry.uid.isEmpty()) {
                // A grouped row represents the card; let the user pick a read.
                openTimeline(entry);
            } else {
                openCard(entry);
            }
        });

        refreshList();

        // Accept a card JSON shared by another app (e.g. the HCE app).
        if (savedInstanceState == null) {
            handleImportIntent(getIntent());
        }

        // Debug-only hook so an export can be imported from a script:
        // am start ... --es importPath /data/user/0/<pkg>/files/export.json
        // Run once only: a rotation must not re-import the same file.
        if (savedInstanceState == null && BuildConfig.DEBUG) {
            String importPath = getIntent().getStringExtra("importPath");
            if (importPath != null && !importPath.isEmpty()) {
                getIntent().removeExtra("importPath");
                try {
                    java.io.File file = new java.io.File(importPath);
                    byte[] data = new byte[(int) file.length()];
                    try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                        int offset = 0;
                        while (offset < data.length) {
                            int read = in.read(data, offset, data.length - offset);
                            if (read < 0) break;
                            offset += read;
                        }
                    }
                    importAsync(new String(data, java.nio.charset.StandardCharsets.UTF_8), "file");
                } catch (Exception e) {
                    FileLog.e(TAG, "debug import failed: " + e.getMessage(), e);
                }
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshList();
    }

    private static final String PREFS = "app_state";
    private static final String KEY_LAST_REDECODE_VERSION = "last_redecode_version";
    private static final String KEY_LAST_REDECODE_SCHEMA = "last_redecode_schema";

    /**
     * Re-decodes stored cards once after an app update, so improved product
     * names/codes and serials reach existing scans. Runs in the background and
     * keeps the user's labels intact.
     */
    private void maybeRedeodeAfterUpdate() {
        final int version = BuildConfig.VERSION_CODE;
        final int schema = CardDatabase.SCHEMA_VERSION;
        final android.content.SharedPreferences prefs =
                getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getInt(KEY_LAST_REDECODE_VERSION, 0) == version
                && prefs.getInt(KEY_LAST_REDECODE_SCHEMA, 0) == schema) {
            return;
        }

        new Thread(() -> {
            int updated = 0;
            try {
                updated = db.redecodeAll();
            } catch (Exception e) {
                FileLog.e(TAG, "redecodeAll failed: " + e.getMessage(), e);
            }
            prefs.edit()
                    .putInt(KEY_LAST_REDECODE_VERSION, version)
                    .putInt(KEY_LAST_REDECODE_SCHEMA, schema)
                    .apply();
            final int count = updated;
            runOnUiThread(() -> {
                if (count > 0) {
                    Toast.makeText(this,
                            "Re-decoded " + count + " card" + (count != 1 ? "s" : "")
                                    + " with the current decoder",
                            Toast.LENGTH_LONG).show();
                }
                refreshList();
            });
        }, "card-redecode").start();
    }

    @Override
    protected void onDestroy() {
        searchHandler.removeCallbacks(searchRunnable);
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("sortMode", sortMode);
        outState.putBoolean("groupByUid", groupByUid);
        outState.putLong("folderFilter", folderFilter);
        outState.putLong("tagFilter", tagFilter);
        if (searchInput != null) {
            outState.putString("search", searchInput.getText().toString());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleImportIntent(intent);
    }

    /** Imports card JSON shared by another app via ACTION_SEND / ACTION_VIEW. */
    private void handleImportIntent(Intent intent) {
        if (intent == null) return;
        String json = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (json == null || json.trim().isEmpty()) {
            Uri uri = intent.getData();
            if (uri == null) {
                uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            }
            if (uri != null) json = readText(uri);
        }
        if (json != null && !json.trim().isEmpty()) {
            importAsync(json.trim(), "intent");
        }
        // Consume so a rotation or a later resume cannot import it again.
        intent.removeExtra(Intent.EXTRA_TEXT);
        intent.removeExtra(Intent.EXTRA_STREAM);
        intent.setData(null);
    }

    private String readText(Uri uri) {
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            FileLog.e(TAG, "readText failed: " + e.getMessage(), e);
            return null;
        }
    }

    private void refreshList() {
        if (cardList != null) cardList.clearChoices();
        String query = searchInput == null ? "" : searchInput.getText().toString();
        List<CardDatabase.CardEntry> loaded = db.queryCards(
                query, sortMode, groupByUid, folderFilter, tagFilter, PAGE_SIZE + 1, 0);
        hasMore = loaded.size() > PAGE_SIZE;
        if (hasMore) loaded = new ArrayList<>(loaded.subList(0, PAGE_SIZE));
        if (adapter == null) {
            adapter = new CardAdapter(loaded);
            cardList.setAdapter(adapter);
        } else {
            adapter.replaceData(loaded);
        }
        loadingMore = false;

        boolean empty = loaded.isEmpty();
        emptyText.setVisibility(empty ? View.VISIBLE : View.GONE);
        cardList.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) {
            emptyText.setText(query.trim().isEmpty()
                    ? "No cards scanned yet.\nTap the button above to scan your first card."
                    : "No cards match \"" + query.trim() + "\".");
        }
        updateCount();
    }

    private void updateCount() {
        int count = adapter == null ? 0 : adapter.getCount();
        String more = hasMore ? "+" : "";
        if (groupByUid) {
            int scans = adapter == null ? 0 : adapter.totalScans();
            cardCount.setText(count + more + " card" + (count != 1 ? "s" : "")
                    + " · " + scans + more + " read" + (scans != 1 ? "s" : ""));
        } else {
            cardCount.setText(count + more + " read" + (count != 1 ? "s" : ""));
        }
    }

    private void loadMore() {
        if (!hasMore || loadingMore || adapter == null) return;
        loadingMore = true;
        String query = searchInput == null ? "" : searchInput.getText().toString();
        List<CardDatabase.CardEntry> more = db.queryCards(
                query, sortMode, groupByUid, folderFilter, tagFilter,
                PAGE_SIZE + 1, adapter.getCount());
        hasMore = more.size() > PAGE_SIZE;
        if (hasMore) more = new ArrayList<>(more.subList(0, PAGE_SIZE));
        adapter.appendData(more);
        loadingMore = false;
        updateCount();
    }

    private void updateControls() {
        if (sortButton != null) sortButton.setText("Sort: " + sortLabel(sortMode));
        if (groupButton != null) groupButton.setText(groupByUid ? "Group: Serial" : "Group: Off");
        if (tagsButton != null) {
            tagsButton.setText(tagFilter == CardDatabase.TAG_ALL
                    ? "Tags"
                    : "Tag: " + tagName(tagFilter));
        }
    }

    private String tagName(long id) {
        for (CardDatabase.Tag tag : db.getTags()) {
            if (tag.id == id) return tag.name;
        }
        return "?";
    }

    private static String sortLabel(int mode) {
        switch (mode) {
            case CardDatabase.SORT_OLDEST: return "Oldest";
            case CardDatabase.SORT_NAME: return "Name";
            case CardDatabase.SORT_SCANS: return "Most scans";
            case CardDatabase.SORT_RECENT:
            default: return "Recent";
        }
    }

    private static int sortIndex(int mode) {
        switch (mode) {
            case CardDatabase.SORT_OLDEST: return 1;
            case CardDatabase.SORT_NAME: return 2;
            case CardDatabase.SORT_SCANS: return 3;
            case CardDatabase.SORT_RECENT:
            default: return 0;
        }
    }

    /** Short display form of a stored serial ("OPUS:04A1B2C3" -> "04A1B2C3"). */
    private static String shortSerial(String uid) {
        int colon = uid.indexOf(':');
        String hex = colon >= 0 ? uid.substring(colon + 1) : uid;
        return hex.length() > 8 ? hex.substring(0, 8) + "…" : hex;
    }

    private void showSortDialog() {
        String[] labels = {"Recent first", "Oldest first", "Name (A-Z)", "Most scans"};
        int[] modes = {
                CardDatabase.SORT_RECENT,
                CardDatabase.SORT_OLDEST,
                CardDatabase.SORT_NAME,
                CardDatabase.SORT_SCANS
        };
        new AlertDialog.Builder(this)
                .setTitle("Sort cards")
                .setSingleChoiceItems(labels, sortIndex(sortMode), (dialog, which) -> {
                    sortMode = modes[which];
                    updateControls();
                    refreshList();
                    dialog.dismiss();
                })
                .show();
    }

    private void refreshFolderSpinner() {
        if (folderSpinner == null) return;
        List<CardDatabase.Folder> folders = db.getFolders();
        List<String> names = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        names.add("All cards");
        ids.add((long) CardDatabase.FOLDER_ALL);
        names.add("Unfiled");
        ids.add((long) CardDatabase.FOLDER_UNFILED);
        names.add("Smart: Not scanned in 90 days");
        ids.add(CardDatabase.SMART_STALE);
        names.add("Smart: Unknown product");
        ids.add(CardDatabase.SMART_UNKNOWN);
        names.add("Smart: Multi-product");
        ids.add(CardDatabase.SMART_MULTI);
        for (CardDatabase.Folder folder : folders) {
            names.add(folder.name);
            ids.add(folder.id);
        }
        int selected = 0;
        for (int i = 0; i < ids.size(); i++) {
            if (ids.get(i) == folderFilter) {
                selected = i;
                break;
            }
        }
        folderFilterIds.clear();
        folderFilterIds.addAll(ids);
        updatingFolderSpinner = true;
        ArrayAdapter<String> spinnerAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, names);
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        folderSpinner.setAdapter(spinnerAdapter);
        folderSpinner.setSelection(selected);
        updatingFolderSpinner = false;
    }

    private void setupMultiSelect() {
        cardList.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE_MODAL);
        cardList.setMultiChoiceModeListener(new AbsListView.MultiChoiceModeListener() {
            @Override
            public void onItemCheckedStateChanged(ActionMode mode, int position,
                                                  long id, boolean checked) {
                mode.setTitle(cardList.getCheckedItemCount() + " selected");
            }

            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                mode.getMenuInflater().inflate(R.menu.history_selection, menu);
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                return false;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                List<CardDatabase.CardEntry> entries = getCheckedEntries();
                if (entries.isEmpty()) return false;
                int id = item.getItemId();
                if (id == R.id.action_move) {
                    showMoveDialog(entries, mode);
                    return true;
                }
                if (id == R.id.action_delete) {
                    confirmDelete(entries, mode);
                    return true;
                }
                return false;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
            }
        });
    }

    private List<CardDatabase.CardEntry> getCheckedEntries() {
        List<CardDatabase.CardEntry> entries = new ArrayList<>();
        android.util.SparseBooleanArray checked = cardList.getCheckedItemPositions();
        for (int i = 0; i < checked.size(); i++) {
            if (!checked.valueAt(i)) continue;
            int position = checked.keyAt(i);
            if (position >= 0 && position < adapter.getCount()) {
                entries.add((CardDatabase.CardEntry) adapter.getItem(position));
            }
        }
        return entries;
    }

    private void showFolderManager() {
        List<CardDatabase.Folder> folders = db.getFolders();
        String[] items = new String[folders.size() + 3];
        for (int i = 0; i < folders.size(); i++) items[i] = folders.get(i).name;
        items[folders.size()] = "New folder…";
        items[folders.size() + 1] = "Manage tags…";
        items[folders.size() + 2] = "Clean duplicates…";
        new AlertDialog.Builder(this)
                .setTitle("Organize")
                .setItems(items, (dialog, which) -> {
                    if (which == folders.size()) {
                        showCreateFolderDialog();
                    } else if (which == folders.size() + 1) {
                        showTagManager();
                    } else if (which == folders.size() + 2) {
                        confirmCleanDuplicates();
                    } else {
                        showFolderOptions(folders.get(which));
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showCreateFolderDialog() {
        EditText input = new EditText(this);
        input.setHint("Folder name");
        new AlertDialog.Builder(this)
                .setTitle("New folder")
                .setView(input)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        db.createFolder(name);
                        refreshFolderSpinner();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showFolderOptions(CardDatabase.Folder folder) {
        String[] options = {"Rename", "Delete"};
        new AlertDialog.Builder(this)
                .setTitle(folder.name)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        showRenameFolderDialog(folder);
                    } else {
                        confirmDeleteFolder(folder);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRenameFolderDialog(CardDatabase.Folder folder) {
        EditText input = new EditText(this);
        input.setText(folder.name);
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("Rename folder")
                .setView(input)
                .setPositiveButton("Rename", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        db.renameFolder(folder.id, name);
                        refreshFolderSpinner();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteFolder(CardDatabase.Folder folder) {
        new AlertDialog.Builder(this)
                .setTitle("Delete folder")
                .setMessage("Delete \"" + folder.name + "\"? Cards in it move to Unfiled.")
                .setPositiveButton("Delete", (dialog, which) -> {
                    db.deleteFolder(folder.id);
                    if (folderFilter == folder.id) {
                        folderFilter = CardDatabase.FOLDER_ALL;
                    }
                    refreshFolderSpinner();
                    refreshList();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showMoveDialog(List<CardDatabase.CardEntry> entries) {
        showMoveDialog(entries, null);
    }

    private void showMoveDialog(List<CardDatabase.CardEntry> entries, ActionMode mode) {
        List<CardDatabase.Folder> folders = db.getFolders();
        String[] items = new String[folders.size() + 2];
        items[0] = "Unfiled";
        for (int i = 0; i < folders.size(); i++) items[i + 1] = folders.get(i).name;
        items[items.length - 1] = "New folder…";
        new AlertDialog.Builder(this)
                .setTitle(entries.size() == 1
                        ? "Move card"
                        : "Move " + entries.size() + " cards")
                .setItems(items, (dialog, which) -> {
                    if (which == items.length - 1) {
                        createFolderAndMove(entries, mode);
                    } else {
                        long target = which == 0
                                ? CardDatabase.FOLDER_UNFILED
                                : folders.get(which - 1).id;
                        db.moveCards(entries, target);
                        refreshFolderSpinner();
                        refreshList();
                        if (mode != null) mode.finish();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void createFolderAndMove(List<CardDatabase.CardEntry> entries, ActionMode mode) {
        EditText input = new EditText(this);
        input.setHint("Folder name");
        new AlertDialog.Builder(this)
                .setTitle("New folder")
                .setView(input)
                .setPositiveButton("Create & move", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        long id = db.createFolder(name);
                        if (id > 0) {
                            db.moveCards(entries, id);
                            refreshFolderSpinner();
                            refreshList();
                            if (mode != null) mode.finish();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDelete(List<CardDatabase.CardEntry> entries, ActionMode mode) {
        new AlertDialog.Builder(this)
                .setTitle("Delete")
                .setMessage("Delete " + entries.size() + " selected card"
                        + (entries.size() != 1 ? "s" : "")
                        + "? All scans of each card are removed.")
                .setPositiveButton("Delete", (dialog, which) -> {
                    db.deleteCards(entries);
                    refreshList();
                    if (mode != null) mode.finish();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTagFilterDialog() {
        List<CardDatabase.Tag> tags = db.getTags();
        String[] items = new String[tags.size() + 1];
        items[0] = "All tags";
        int selected = 0;
        for (int i = 0; i < tags.size(); i++) {
            items[i + 1] = tags.get(i).name;
            if (tags.get(i).id == tagFilter) selected = i + 1;
        }
        new AlertDialog.Builder(this)
                .setTitle("Filter by tag")
                .setSingleChoiceItems(items, selected, (dialog, which) -> {
                    tagFilter = which == 0 ? CardDatabase.TAG_ALL : tags.get(which - 1).id;
                    updateControls();
                    refreshList();
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTagEditor(CardDatabase.CardEntry entry) {
        if (entry.uid == null || entry.uid.isEmpty()) {
            Toast.makeText(this, "No serial recorded for this card", Toast.LENGTH_SHORT).show();
            return;
        }
        List<CardDatabase.Tag> tags = db.getTags();
        if (tags.isEmpty()) {
            showCreateTagDialog(entry);
            return;
        }
        List<Long> current = db.getCardTagIds(entry.uid);
        String[] names = new String[tags.size()];
        boolean[] checked = new boolean[tags.size()];
        for (int i = 0; i < tags.size(); i++) {
            names[i] = tags.get(i).name;
            checked[i] = current.contains(tags.get(i).id);
        }
        new AlertDialog.Builder(this)
                .setTitle("Tags")
                .setMultiChoiceItems(names, checked, (dialog, which, isChecked) -> {
                    checked[which] = isChecked;
                })
                .setPositiveButton("Save", (dialog, which) -> {
                    List<Long> ids = new ArrayList<>();
                    for (int i = 0; i < tags.size(); i++) {
                        if (checked[i]) ids.add(tags.get(i).id);
                    }
                    db.setCardTags(entry.uid, ids);
                    refreshList();
                })
                .setNeutralButton("New tag", (dialog, which) -> showCreateTagDialog(entry))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showCreateTagDialog(CardDatabase.CardEntry entry) {
        EditText input = new EditText(this);
        input.setHint("Tag name");
        new AlertDialog.Builder(this)
                .setTitle("New tag")
                .setView(input)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        db.createTag(name);
                        if (entry != null) {
                            showTagEditor(entry);
                        } else {
                            showTagManager();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTagManager() {
        List<CardDatabase.Tag> tags = db.getTags();
        String[] items = new String[tags.size() + 1];
        for (int i = 0; i < tags.size(); i++) items[i] = tags.get(i).name;
        items[tags.size()] = "New tag…";
        new AlertDialog.Builder(this)
                .setTitle("Tags")
                .setItems(items, (dialog, which) -> {
                    if (which == tags.size()) {
                        showCreateTagDialog(null);
                    } else {
                        showTagOptions(tags.get(which));
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showTagOptions(CardDatabase.Tag tag) {
        String[] options = {"Rename", "Delete"};
        new AlertDialog.Builder(this)
                .setTitle(tag.name)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        showRenameTagDialog(tag);
                    } else {
                        confirmDeleteTag(tag);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRenameTagDialog(CardDatabase.Tag tag) {
        EditText input = new EditText(this);
        input.setText(tag.name);
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("Rename tag")
                .setView(input)
                .setPositiveButton("Rename", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        db.renameTag(tag.id, name);
                        updateControls();
                        refreshList();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteTag(CardDatabase.Tag tag) {
        new AlertDialog.Builder(this)
                .setTitle("Delete tag")
                .setMessage("Delete \"" + tag.name + "\"? It is removed from all cards.")
                .setPositiveButton("Delete", (dialog, which) -> {
                    db.deleteTag(tag.id);
                    if (tagFilter == tag.id) {
                        tagFilter = CardDatabase.TAG_ALL;
                    }
                    updateControls();
                    refreshList();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmCleanDuplicates() {
        new AlertDialog.Builder(this)
                .setTitle("Clean duplicates")
                .setMessage("Remove older scans that are identical to a newer scan "
                        + "of the same card?")
                .setPositiveButton("Clean", (dialog, which) -> {
                    new Thread(() -> {
                        int removed = db.cleanDuplicates();
                        runOnUiThread(() -> {
                            Toast.makeText(this,
                                    removed + " duplicate scan"
                                            + (removed != 1 ? "s" : "") + " removed",
                                    Toast.LENGTH_LONG).show();
                            refreshList();
                        });
                    }, "dedupe").start();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void startScan(boolean fullEnumeration) {
        if (fullEnumeration) {
            // Show warning dialog before deep scan
            AlertDialog.Builder builder = new AlertDialog.Builder(this);
            builder.setTitle("Deep Enumeration Scan");
            builder.setMessage("This will probe ~400 file IDs on the card.\n\n"
                    + "• Hold the card steady for ~8 seconds\n"
                    + "• Only works on OPUS cards (temp tickets scan normally)\n"
                    + "• Read-only commands — cannot modify the card\n\n"
                    + "Proceed?");
            builder.setPositiveButton("Start Scan", (dialog, which) -> {
                Intent intent = new Intent(this, MainActivity.class);
                intent.putExtra("returnResult", true);
                intent.putExtra("fullEnumeration", true);
                startActivityForResult(intent, 1002);
            });
            builder.setNegativeButton("Cancel", null);
            builder.show();
        } else {
            // Normal quick scan
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra("returnResult", true);
            startActivityForResult(intent, 1002);
        }
    }

    /** Rebuilds a saved card and restores its diagnostic extras. */
    private Card cardFromEntry(CardDatabase.CardEntry entry) {
        Card card = Card.fromRawSerialize(entry.rawXml);
        if (card != null && entry.extraData != null && !entry.extraData.isEmpty()) {
            card.getExtraData().putAll(entry.extraData);
        }
        return card;
    }

    private void openCard(CardDatabase.CardEntry entry) {
        try {
            if (entry.rawXml == null || entry.rawXml.isEmpty()) {
                Toast.makeText(this, "Cannot open: no card data", Toast.LENGTH_SHORT).show();
                return;
            }

            Card card = cardFromEntry(entry);
            if (card == null) {
                FileLog.e(TAG, "openCard: fromRawSerialize returned null for " + entry.rawXml.substring(0, Math.min(entry.rawXml.length(), 80)));
                Toast.makeText(this, "Cannot open: invalid card data", Toast.LENGTH_SHORT).show();
                return;
            }

            Intent intent = new Intent(this, CardActivity.class);
            intent.putExtra("Card", card);
            intent.putExtra("entryId", entry.id);
            intent.putExtra("entryName", entry.getDisplayName());
            intent.putExtra("entryUid", entry.uid);
            startActivity(intent);
        } catch (Exception e) {
            FileLog.e(TAG, "openCard error: " + e.getMessage(), e);
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openCardFromCard(Card card, long entryId) {
        Intent intent = new Intent(this, CardActivity.class);
        intent.putExtra("Card", card);
        // A freshly scanned card is already in the DB; keep its row id so the
        // rename/duplicate/delete actions in CardActivity affect that row.
        intent.putExtra("entryId", entryId);
        startActivity(intent);
    }

    private void showImportDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Import Card");

        String[] options = {"Paste from clipboard", "Choose a file"};
        builder.setItems(options, (dialog, which) -> {
            if (which == 0) {
                // Paste from clipboard
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clipboard.hasPrimaryClip()) {
                    CharSequence pasted = clipboard.getPrimaryClip().getItemAt(0).getText();
                    if (pasted != null) {
                        importAsync(pasted.toString(), "clipboard");
                    } else {
                        Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show();
                }
            } else {
                // Choose a file
                try {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("application/json");
                    startActivityForResult(intent, 1001);
                } catch (Exception e) {
                    Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1002 && resultCode == RESULT_OK && data != null) {
            // Card scanned via MainActivity — save and open
            Card card = (Card) data.getSerializableExtra("Card");
            if (card != null) {
                long entryId = db.saveCard(card);
                refreshList();
                openCardFromCard(card, entryId);
            }
        } else if (requestCode == 1001 && resultCode == RESULT_OK && data != null) {
            try {
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(getContentResolver().openInputStream(data.getData())));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                String json = sb.toString().trim();
                importAsync(json, "");
            } catch (Exception e) {
                Toast.makeText(this, "Import error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    /** Runs the import and its re-decode off the UI thread. */
    private void importAsync(String json, String source) {
        Toast.makeText(this, "Importing…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            List<Long> ids = importAll(json);
            runOnUiThread(() -> {
                if (!ids.isEmpty()) {
                    int imported = ids.size();
                    String suffix = source.isEmpty() ? "" : " from " + source;
                    Toast.makeText(this, imported + " card" + (imported != 1 ? "s" : "")
                            + " imported" + suffix + "!", Toast.LENGTH_SHORT).show();
                    refreshList();
                    if (ids.size() == 1) {
                        CardDatabase.CardEntry entry = db.getCard(ids.get(0));
                        if (entry != null) openCard(entry);
                    }
                } else {
                    Toast.makeText(this, "Invalid JSON format", Toast.LENGTH_SHORT).show();
                }
            });
        }, "card-import").start();
    }

    private List<Long> importAll(String json) {
        List<Long> ids = new ArrayList<>();
        try {
            json = json.trim();
            if (json.startsWith("[")) {
                // JSON array — import each card
                org.json.JSONArray arr = new org.json.JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    String cardJson = arr.getJSONObject(i).toString();
                    long id = db.importFromJson(cardJson);
                    if (id >= 0) ids.add(id);
                }
            } else {
                // Single JSON object
                long id = db.importFromJson(json);
                if (id >= 0) ids.add(id);
            }
        } catch (Exception e) {
            FileLog.e(TAG, "importAll error: " + e.getMessage());
        }
        return ids;
    }

    private void showExportAllDialog() {
        List<CardDatabase.CardEntry> cards =
                db.queryCards("", CardDatabase.SORT_RECENT, false, CardDatabase.FOLDER_ALL);
        if (cards.isEmpty()) {
            Toast.makeText(this, "No cards to export", Toast.LENGTH_SHORT).show();
            return;
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Export All Cards (" + cards.size() + ")");

        String[] options = {"Copy to clipboard", "Save to file"};
        builder.setItems(options, (dialog, which) -> {
            String json = buildExportJson(cards);
            if (json == null) {
                Toast.makeText(this, "Export error", Toast.LENGTH_SHORT).show();
                return;
            }
            if (which == 0) {
                // Copy to clipboard
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                ClipData clip = ClipData.newPlainText("cards_json", json);
                clipboard.setPrimaryClip(clip);
                Toast.makeText(this, cards.size() + " card" + (cards.size() != 1 ? "s" : "") + " copied to clipboard", Toast.LENGTH_SHORT).show();
            } else {
                // Save to a user-chosen location
                SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
                String filename = "OpusDecoder_export_" + sdf.format(new Date()) + ".json";
                PendingExport.set(json);
                saveJsonLauncher.launch(filename);
            }
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    private org.json.JSONObject cardJsonForEntry(CardDatabase.CardEntry entry) {
        try {
            Card card = cardFromEntry(entry);
            if (card == null) return null;
            org.json.JSONObject obj = new org.json.JSONObject(card.rawJson());
            obj.put("name", entry.getDisplayName());
            if (entry.label != null && !entry.label.isEmpty()) {
                obj.put("label", entry.label);
            }
            obj.put("scanTime", entry.scanTime);
            if (entry.folderName != null && !entry.folderName.isEmpty()) {
                obj.put("folder", entry.folderName);
            }
            if (entry.tagNames != null && !entry.tagNames.isEmpty()) {
                org.json.JSONArray tags = new org.json.JSONArray();
                for (String tag : entry.tagNames.split(",")) {
                    String name = tag.trim();
                    if (!name.isEmpty()) tags.put(name);
                }
                if (tags.length() > 0) obj.put("tags", tags);
            }
            return obj;
        } catch (Exception e) {
            FileLog.e(TAG, "cardJsonForEntry error: " + e.getMessage());
            return null;
        }
    }

    private String buildExportJson(List<CardDatabase.CardEntry> cards) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (CardDatabase.CardEntry entry : cards) {
                org.json.JSONObject obj = cardJsonForEntry(entry);
                if (obj != null) arr.put(obj);
            }
            return arr.toString(2);
        } catch (Exception e) {
            FileLog.e(TAG, "buildExportJson error: " + e.getMessage());
            return null;
        }
    }

    // ---- Adapter ----
    private class CardAdapter extends BaseAdapter {
        private List<CardDatabase.CardEntry> items;
        private SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);

        CardAdapter(List<CardDatabase.CardEntry> items) {
            this.items = items;
        }

        void replaceData(List<CardDatabase.CardEntry> newItems) {
            this.items = newItems;
            notifyDataSetChanged();
        }

        void appendData(List<CardDatabase.CardEntry> more) {
            items.addAll(more);
            notifyDataSetChanged();
        }

        int totalScans() {
            int total = 0;
            for (CardDatabase.CardEntry entry : items) total += entry.scanCount;
            return total;
        }

        @Override
        public int getCount() { return items.size(); }

        @Override
        public Object getItem(int pos) { return items.get(pos); }

        @Override
        public long getItemId(int pos) { return items.get(pos).id; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = getLayoutInflater().inflate(R.layout.item_card_history, parent, false);
            }

            CardDatabase.CardEntry entry = items.get(pos);

            ImageView icon = v.findViewById(R.id.cardIcon);
            TextView name = v.findViewById(R.id.cardName);
            TextView detail = v.findViewById(R.id.cardDetail);

            // Set icon based on card type — use real card icons
            if ("OPUS".equals(entry.cardType)) {
                icon.setImageResource(R.mipmap.opus);
            } else {
                icon.setImageResource(R.drawable.ic_occasional_card);
            }

            // Card name
            name.setText(entry.getDisplayName());

            // Detail line: type + product summary + scan count + date + serial
            StringBuilder sb = new StringBuilder();
            sb.append(entry.cardType);
            if (entry.productSummary != null && !entry.productSummary.isEmpty()) {
                sb.append(" · ").append(entry.productSummary);
            }
            if (entry.folderName != null && !entry.folderName.isEmpty()) {
                sb.append(" · ").append(entry.folderName);
            }
            if (entry.tagNames != null && !entry.tagNames.isEmpty()) {
                sb.append(" · ").append(entry.tagNames);
            }
            if (groupByUid) {
                sb.append(" · ").append(entry.scanCount)
                        .append(entry.scanCount == 1 ? " read" : " reads")
                        .append(" · latest ");
            } else {
                sb.append(" · ");
            }
            sb.append(sdf.format(new Date(entry.scanTime)));
            if (entry.uid != null && !entry.uid.isEmpty()) {
                sb.append(" · ").append(shortSerial(entry.uid));
            } else if (entry.operatorId != 0) {
                sb.append(" · Op ").append(entry.operatorId);
            }
            detail.setText(sb.toString());

            // Arrow → context menu
            ImageView arrow = v.findViewById(R.id.arrowIcon);
            arrow.setOnClickListener(v1 -> showCardMenu(entry, v1));

            v.setActivated(cardList.isItemChecked(pos));
            return v;
        }
    }

    private void showCardMenu(CardDatabase.CardEntry entry, View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, "Rename");
        popup.getMenu().add(0, 2, 0, "Export JSON");
        popup.getMenu().add(0, 3, 0, "Copy JSON");
        popup.getMenu().add(0, 4, 0, "Duplicate");
        popup.getMenu().add(0, 5, 0, "Delete");
        popup.getMenu().add(0, 6, 0, "Compare");
        popup.getMenu().add(0, 8, 0, "Move to folder");
        if (entry.uid != null && !entry.uid.isEmpty()) {
            popup.getMenu().add(0, 7, 0, "Timeline (" + entry.scanCount + " reads)");
            popup.getMenu().add(0, 9, 0, "Tags…");
        }

        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: // Rename
                    renameCardDialog(entry);
                    return true;
                case 2: // Export JSON
                    exportCardJson(entry);
                    return true;
                case 3: // Copy JSON
                    copyCardJson(entry);
                    return true;
                case 4: // Duplicate
                    db.duplicateCard(entry.id);
                    refreshList();
                    Toast.makeText(this, "Card duplicated", Toast.LENGTH_SHORT).show();
                    return true;
                case 5: // Delete
                    deleteCardDialog(entry);
                    return true;
                case 6: // Compare
                    showCompareDialog(entry);
                    return true;
                case 7: // Timeline of this serial
                    openTimeline(entry);
                    return true;
                case 8: { // Move to folder
                    List<CardDatabase.CardEntry> one = new ArrayList<>();
                    one.add(entry);
                    showMoveDialog(one);
                    return true;
                }
                case 9: // Tags
                    showTagEditor(entry);
                    return true;
            }
            return false;
        });
        popup.show();
    }

    private void renameCardDialog(CardDatabase.CardEntry entry) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Rename Card");

        final EditText input = new EditText(this);
        input.setText(entry.getDisplayName());
        input.setSelectAllOnFocus(true);
        builder.setView(input);

        builder.setPositiveButton("Rename", (dialog, which) -> {
            String newName = input.getText().toString().trim();
            if (!newName.isEmpty()) {
                db.renameCardOrGroup(entry, newName);
                refreshList();
            }
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    private void deleteCardDialog(CardDatabase.CardEntry entry) {
        boolean whole = entry.uid != null && !entry.uid.isEmpty() && entry.scanCount > 1;
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Delete Card");
        builder.setMessage(whole
                ? "Delete \"" + entry.getDisplayName() + "\" and all " + entry.scanCount + " scans?"
                : "Delete \"" + entry.getDisplayName() + "\"?");
        builder.setPositiveButton("Delete", (dialog, which) -> {
            db.deleteCardOrGroup(entry);
            refreshList();
        });
        builder.setNegativeButton("Cancel", null);
        builder.show();
    }

    private void openTimeline(CardDatabase.CardEntry entry) {
        if (entry.uid == null || entry.uid.isEmpty()) {
            Toast.makeText(this, "No serial recorded for this card", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, CardTimelineActivity.class);
        intent.putExtra(CardTimelineActivity.EXTRA_UID, entry.uid);
        intent.putExtra(CardTimelineActivity.EXTRA_NAME, entry.getDisplayName());
        startActivity(intent);
    }

    private void exportCardJson(CardDatabase.CardEntry entry) {
        try {
            Card card = cardFromEntry(entry);
            if (card == null) {
                Toast.makeText(this, "Cannot export: invalid card data", Toast.LENGTH_SHORT).show();
                return;
            }
            org.json.JSONObject obj = cardJsonForEntry(entry);
            if (obj == null) {
                Toast.makeText(this, "Cannot export: invalid card data", Toast.LENGTH_SHORT).show();
                return;
            }
            String json = obj.toString(2);
            String type = card.getType() == Card.CardType.OPUS ? "OPUS" : "MIFARE";
            String code = String.format("%04X", card.getProductCode());
            SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
            String filename = type + "_" + code + "_" + sdf.format(new Date()) + ".json";

            PendingExport.set(json);
            saveJsonLauncher.launch(filename);
        } catch (Exception e) {
            Toast.makeText(this, "Export error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void writePendingExport(Uri uri) {
        if (uri == null) {
            // User cancelled the save dialog.
            PendingExport.clear();
            return;
        }
        String json = PendingExport.take();
        if (json == null) {
            Toast.makeText(this, "Export cancelled", Toast.LENGTH_SHORT).show();
            return;
        }
        try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os == null) {
                throw new IOException("Could not open the selected file");
            }
            os.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            os.flush();
            Toast.makeText(this, "Saved to selected location", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Save error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void copyCardJson(CardDatabase.CardEntry entry) {
        try {
            Card card = cardFromEntry(entry);
            if (card == null) {
                Toast.makeText(this, "Cannot copy: invalid card data", Toast.LENGTH_SHORT).show();
                return;
            }
            String json = card.rawJson();
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("card_json", json);
            clipboard.setPrimaryClip(clip);
            Toast.makeText(this, "JSON copied to clipboard", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Copy error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void showCompareDialog(CardDatabase.CardEntry entry) {
        List<CardDatabase.CardEntry> sameCard = new ArrayList<>();
        if (entry.uid != null && !entry.uid.isEmpty()) {
            for (CardDatabase.CardEntry scan : db.getScansForUid(entry.uid)) {
                if (scan.id != entry.id) sameCard.add(scan);
            }
        }
        if (!sameCard.isEmpty()) {
            showScanPicker(entry, sameCard);
        } else {
            showOtherCardPicker(entry);
        }
    }

    private void showScanPicker(CardDatabase.CardEntry entry,
                                List<CardDatabase.CardEntry> scans) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        String[] labels = new String[scans.size()];
        for (int i = 0; i < scans.size(); i++) {
            CardDatabase.CardEntry scan = scans.get(i);
            String product = scan.productSummary;
            if (product == null || product.isEmpty()) product = scan.productName;
            labels[i] = sdf.format(new Date(scan.scanTime))
                    + (product == null || product.isEmpty() ? "" : " · " + product);
        }
        new AlertDialog.Builder(this)
                .setTitle("Compare with another scan")
                .setItems(labels, (dialog, which) -> showDiff(entry, scans.get(which)))
                .setNeutralButton("Another card",
                        (dialog, which) -> showOtherCardPicker(entry))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showOtherCardPicker(CardDatabase.CardEntry entry) {
        List<CardDatabase.CardEntry> others = new ArrayList<>();
        for (CardDatabase.CardEntry card :
                db.queryCards("", CardDatabase.SORT_RECENT, true, CardDatabase.FOLDER_ALL)) {
            if (card.id == entry.id) continue;
            if (entry.uid != null && entry.uid.equals(card.uid)) continue;
            if (entry.cardType != null && !entry.cardType.equals(card.cardType)) continue;
            others.add(card);
        }
        if (others.isEmpty()) {
            Toast.makeText(this, "No other cards to compare", Toast.LENGTH_SHORT).show();
            return;
        }
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        String[] labels = new String[others.size()];
        for (int i = 0; i < others.size(); i++) {
            CardDatabase.CardEntry card = others.get(i);
            String product = card.productSummary;
            labels[i] = card.getDisplayName()
                    + (product == null || product.isEmpty() ? "" : " · " + product)
                    + " · " + sdf.format(new Date(card.scanTime));
        }
        new AlertDialog.Builder(this)
                .setTitle("Compare with another card")
                .setItems(labels, (dialog, which) -> showDiff(entry, others.get(which)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDiff(CardDatabase.CardEntry a, CardDatabase.CardEntry b) {
        CardDatabase.CardEntry older = a.scanTime <= b.scanTime ? a : b;
        CardDatabase.CardEntry newer = older == a ? b : a;
        Card cardA = cardFromEntry(a);
        Card cardB = cardFromEntry(b);
        Card olderCard = older == a ? cardA : cardB;
        Card newerCard = older == a ? cardB : cardA;

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        StringBuilder sb = new StringBuilder();
        sb.append(older.getDisplayName()).append("  →  ").append(newer.getDisplayName()).append("\n");
        sb.append(sdf.format(new Date(older.scanTime)))
                .append("  →  ")
                .append(sdf.format(new Date(newer.scanTime))).append("\n");

        boolean sameSerial = older.uid != null && !older.uid.isEmpty()
                && older.uid.equals(newer.uid);
        if (sameSerial) {
            sb.append("Same card · ").append(serialOf(newer.uid));
        } else {
            sb.append("Different cards");
            if (older.uid != null && !older.uid.isEmpty()) {
                sb.append(" · ").append(serialOf(older.uid));
            }
            if (newer.uid != null && !newer.uid.isEmpty()) {
                sb.append(" ↔ ").append(serialOf(newer.uid));
            }
        }
        sb.append("\n\n");

        for (String change : CardDiff.between(olderCard, newerCard)) {
            sb.append("• ").append(change).append("\n");
        }

        final String report = sb.toString();
        TextView textView = new TextView(this);
        textView.setText(report);
        textView.setTextSize(13);
        textView.setPadding(24, 16, 24, 16);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(textView);

        new AlertDialog.Builder(this)
                .setTitle("Card Diff")
                .setView(scroll)
                .setPositiveButton("OK", null)
                .setNeutralButton("Raw diff", (dialog, which) -> showRawDiff(a, b))
                .setNegativeButton("Copy", (dialog, which) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    ClipData clip = ClipData.newPlainText("card_diff", report);
                    clipboard.setPrimaryClip(clip);
                    Toast.makeText(this, "Diff copied", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private static String serialOf(String uid) {
        if (uid == null) return "";
        int colon = uid.indexOf(':');
        return colon >= 0 ? uid.substring(colon + 1) : uid;
    }

    private void showRawDiff(CardDatabase.CardEntry a, CardDatabase.CardEntry b) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("=== CARD COMPARE ===\n\n");
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            sb.append("A: ").append(a.getDisplayName()).append(" (").append(sdf.format(new Date(a.scanTime))).append(")\n");
            sb.append("B: ").append(b.getDisplayName()).append(" (").append(sdf.format(new Date(b.scanTime))).append(")\n\n");

            // Compare raw XML pages
            String rawA = a.rawXml != null ? a.rawXml : "";
            String rawB = b.rawXml != null ? b.rawXml : "";

            if (rawA.contains("<Mifare>") && rawB.contains("<Mifare>")) {
                sb.append("--- MIFARE Page Diff ---\n");
                java.util.Map<Integer, String> pagesA = parseMifarePages(rawA);
                java.util.Map<Integer, String> pagesB = parseMifarePages(rawB);
                for (int i = 0; i < 16; i++) {
                    String hexA = pagesA.getOrDefault(i, "00000000");
                    String hexB = pagesB.getOrDefault(i, "00000000");
                    if (!hexA.equals(hexB)) {
                        sb.append(String.format("  Page %2d: %s → %s\n", i, hexA, hexB));
                    }
                }
            }

            if (rawA.contains("<Opus>") && rawB.contains("<Opus>")) {
                sb.append("\n--- OPUS Section Diff ---\n");
                String[] sections = {"ID", "Expiration", "Transit", "Subscription", "Ticket"};
                for (String sec : sections) {
                    String dataA = extractXmlSection(rawA, sec);
                    String dataB = extractXmlSection(rawB, sec);
                    if (!dataA.equals(dataB)) {
                        sb.append("  ").append(sec).append(": CHANGED\n");
                        sb.append("    A: ").append(dataA).append("\n");
                        sb.append("    B: ").append(dataB).append("\n");
                    }
                }
            }

            // Product code diff
            if (a.productCode != b.productCode) {
                sb.append("\nProduct code: 0x").append(String.format("%04X", a.productCode))
                  .append(" → 0x").append(String.format("%04X", b.productCode)).append("\n");
            }

            // Decoded field diff (OPUS only)
            if (rawA.contains("<Opus>") && rawB.contains("<Opus>")) {
                try {
                    Card cardA = Card.fromRawSerialize(rawA);
                    Card cardB = Card.fromRawSerialize(rawB);
                    if (cardA != null && cardB != null) {
                        // Populate bus/operator names from XML lookups
                        for (Trip t : cardA.getTrip()) t.setBusFromXml(this);
                        for (Trip t : cardB.getTrip()) t.setBusFromXml(this);
                        boolean hasDiff = false;
                        sb.append("\n--- Decoded Fields ---\n");

                        // Expiration
                        if (cardA.getExpirationDate() != null || cardB.getExpirationDate() != null) {
                            String expA = cardA.getExpirationDate() != null ? Utils.DateToStringShort(cardA.getExpirationDate()) : "none";
                            String expB = cardB.getExpirationDate() != null ? Utils.DateToStringShort(cardB.getExpirationDate()) : "none";
                            if (!expA.equals(expB)) {
                                sb.append("  Expiration: ").append(expA).append(" → ").append(expB).append("\n");
                                hasDiff = true;
                            }
                        }

                        // Trips
                        java.util.ArrayList<Trip> tripsA = cardA.getTrip();
                        java.util.ArrayList<Trip> tripsB = cardB.getTrip();
                        if (tripsA.size() != tripsB.size()) {
                            sb.append("  Trips: ").append(tripsA.size()).append(" → ").append(tripsB.size()).append("\n");
                            hasDiff = true;
                        }
                        int tripCount = Math.min(tripsA.size(), tripsB.size());
                        for (int i = 0; i < tripCount; i++) {
                            Trip tA = tripsA.get(i);
                            Trip tB = tripsB.get(i);
                            String tripA = tripSummary(tA, i);
                            String tripB = tripSummary(tB, i);
                            if (!tripA.equals(tripB)) {
                                sb.append("  Trip ").append(i + 1).append(":\n");
                                sb.append("    A: ").append(tripA).append("\n");
                                sb.append("    B: ").append(tripB).append("\n");
                                hasDiff = true;
                            }
                        }

                        // Contracts
                        java.util.ArrayList<Contract> contA = cardA.getContract();
                        java.util.ArrayList<Contract> contB = cardB.getContract();
                        if (contA.size() != contB.size()) {
                            sb.append("  Contracts: ").append(contA.size()).append(" → ").append(contB.size()).append("\n");
                            hasDiff = true;
                        }
                        int contractCount = Math.min(contA.size(), contB.size());
                        for (int i = 0; i < contractCount; i++) {
                            Contract cA = contA.get(i);
                            Contract cB = contB.get(i);
                            String conA = contractSummary(cA);
                            String conB = contractSummary(cB);
                            boolean same = conA.equals(conB)
                                && cA.getContractGeneralBitmap() == cB.getContractGeneralBitmap()
                                && cA.getContractProvider() == cB.getContractProvider()
                                && cA.getContractTariff() == cB.getContractTariff()
                                && cA.getSaleAgent() == cB.getSaleAgent()
                                && cA.getUsedCounter() == cB.getUsedCounter()
                                && cA.getUseLimit() == cB.getUseLimit()
                                && cA.getScore() == cB.getScore()
                                && cA.getProductCode() == cB.getProductCode()
                                && cA.getOperatorId() == cB.getOperatorId()
                                && cA.isSubscription() == cB.isSubscription()
                                && cA.isValid() == cB.isValid()
                                && cA.getNbTicket() == cB.getNbTicket();
                            if (!same) {
                                sb.append("  Contract ").append(i + 1).append(":\n");
                                sb.append("    A: ").append(conA).append("\n");
                                sb.append("       Bitmap=").append(cA.getContractGeneralBitmap())
                                  .append(" Provider=").append(cA.getContractProvider())
                                  .append(" Tariff=0x").append(String.format("%04X", cA.getContractTariff()))
                                  .append(" Agent=").append(cA.getSaleAgent())
                                  .append(" Used=").append(cA.getUsedCounter())
                                  .append(" Limit=").append(cA.getUseLimit())
                                  .append(" Score=").append(cA.getScore())
                                  .append(" Sale=").append(cA.getSaleDate() != null ? Utils.DateToStringShort(cA.getSaleDate()) : "?").append("\n");
                                sb.append("    B: ").append(conB).append("\n");
                                sb.append("       Bitmap=").append(cB.getContractGeneralBitmap())
                                  .append(" Provider=").append(cB.getContractProvider())
                                  .append(" Tariff=0x").append(String.format("%04X", cB.getContractTariff()))
                                  .append(" Agent=").append(cB.getSaleAgent())
                                  .append(" Used=").append(cB.getUsedCounter())
                                  .append(" Limit=").append(cB.getUseLimit())
                                  .append(" Score=").append(cB.getScore())
                                  .append(" Sale=").append(cB.getSaleDate() != null ? Utils.DateToStringShort(cB.getSaleDate()) : "?").append("\n");
                                hasDiff = true;
                            }
                        }

                        if (!hasDiff) {
                            sb.append("  (all decoded fields match)\n");
                        }
                    }
                } catch (Exception e) {
                    sb.append("  (decoded field comparison failed: ").append(e.getMessage()).append(")\n");
                }
            }

            final String diffText = sb.toString();
            AlertDialog.Builder builder = new AlertDialog.Builder(this);
            builder.setTitle("Card Diff");

            // Scrollable text view so full diff is visible
            android.widget.ScrollView scroll = new android.widget.ScrollView(this);
            TextView textView = new TextView(this);
            textView.setText(diffText);
            textView.setTextSize(11);
            textView.setTypeface(android.graphics.Typeface.MONOSPACE);
            textView.setPadding(24, 16, 24, 16);
            scroll.addView(textView);
            builder.setView(scroll);

            builder.setPositiveButton("OK", null);
            builder.setNegativeButton("Copy", (dialog, which) -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                ClipData clip = ClipData.newPlainText("card_diff", diffText);
                clipboard.setPrimaryClip(clip);
                Toast.makeText(this, "Diff copied to clipboard", Toast.LENGTH_SHORT).show();
            });
            builder.show();

        } catch (Exception e) {
            Toast.makeText(this, "Compare error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private String tripSummary(Trip t, int index) {
        StringBuilder s = new StringBuilder();
        if (t.getDateTime() != null) {
            s.append(Utils.DateToStringShort(t.getDateTime())).append(" ")
             .append(Utils.TimeToString(t.getDateTime())).append(" · ");
        }
        String bus = t.getBusName();
        s.append(bus == null || bus.isEmpty() ? "bus?" : bus);
        String op = t.getOperatorName();
        if (op != null && !op.isEmpty()) s.append(" (").append(op).append(")");
        if (t.getTransfer()) s.append(" [transfer]");
        return s.toString();
    }

    private String contractSummary(Contract c) {
        StringBuilder s = new StringBuilder();
        s.append(c.getProductName());
        if (c.isSubscription()) {
            if (c.getValidityDate() != null) {
                s.append(" until ").append(Utils.DateToStringShort(c.getValidityDate()));
            }
        } else {
            s.append(" — ").append(c.getNbTicket())
                    .append(c.getNbTicket() == 1 ? " trip left" : " trips left");
        }
        s.append(c.isValid() ? " [valid]" : " [expired]");
        return s.toString();
    }

    private java.util.Map<Integer, String> parseMifarePages(String xml) {
        java.util.Map<Integer, String> map = new java.util.HashMap<>();
        try {
            java.io.ByteArrayInputStream bais = new java.io.ByteArrayInputStream(xml.getBytes("UTF-8"));
            javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            javax.xml.parsers.DocumentBuilder builder = factory.newDocumentBuilder();
            org.w3c.dom.Document doc = builder.parse(bais);
            org.w3c.dom.NodeList pages = doc.getElementsByTagName("List");
            for (int i = 0; i < pages.getLength(); i++) {
                String idxStr = pages.item(i).getAttributes().getNamedItem("index").getNodeValue();
                int idx = Integer.parseInt(idxStr);
                map.put(idx, pages.item(i).getTextContent().trim());
            }
        } catch (Exception ignored) {}
        return map;
    }

    private String extractXmlSection(String xml, String tag) {
        try {
            java.io.ByteArrayInputStream bais = new java.io.ByteArrayInputStream(xml.getBytes("UTF-8"));
            javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            javax.xml.parsers.DocumentBuilder builder = factory.newDocumentBuilder();
            org.w3c.dom.Document doc = builder.parse(bais);
            org.w3c.dom.NodeList nodes = doc.getElementsByTagName(tag);
            if (nodes.getLength() > 0) {
                return nodes.item(0).getTextContent().trim();
            }
        } catch (Exception ignored) {}
        return "";
    }
}