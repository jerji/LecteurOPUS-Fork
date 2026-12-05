package ang3l.opus.decoder;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Read history of one physical card, newest first, with a semantic diff
 * against the previous read.
 */
public class CardTimelineActivity extends AppCompatActivity {
    public static final String EXTRA_UID = "uid";
    public static final String EXTRA_NAME = "name";

    private final List<CardDatabase.CardEntry> scans = new ArrayList<>();
    private final List<Card> cards = new ArrayList<>();

    private CardDatabase db;
    private String uid;
    private String name;
    private TextView title;
    private TextView meta;
    private TextView empty;
    private ListView list;
    private TimelineAdapter adapter;
    private ActivityResultLauncher<String> saveJsonLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_card_timeline);
        Utils.applySystemBarInsets(this);
        Contract.loadProductCodes(this);

        uid = getIntent().getStringExtra(EXTRA_UID);
        name = getIntent().getStringExtra(EXTRA_NAME);
        db = CardDatabase.getInstance(this);

        title = findViewById(R.id.timelineName);
        meta = findViewById(R.id.timelineMeta);
        empty = findViewById(R.id.timelineEmpty);
        list = findViewById(R.id.timelineList);

        saveJsonLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/json"),
                this::writePendingExport);

        adapter = new TimelineAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> openScan(position));
        loadTimeline();
    }

    private void loadTimeline() {
        scans.clear();
        cards.clear();
        scans.addAll(db.getScansForUid(uid));
        for (CardDatabase.CardEntry entry : scans) {
            Card card;
            try {
                card = Card.fromRawSerialize(entry.rawXml);
            } catch (Exception e) {
                card = null;
            }
            if (card != null && entry.extraData != null) {
                card.getExtraData().putAll(entry.extraData);
            }
            cards.add(card);
        }
        adapter.notifyDataSetChanged();
        updateHeader();
    }

    private void updateHeader() {
        if (scans.isEmpty()) {
            title.setText(name == null || name.isEmpty() ? "Card timeline" : name);
            meta.setText("No reads");
            empty.setVisibility(View.VISIBLE);
            list.setVisibility(View.GONE);
            return;
        }
        empty.setVisibility(View.GONE);
        list.setVisibility(View.VISIBLE);

        CardDatabase.CardEntry latest = scans.get(0);
        String display = latest.label;
        if (display == null || display.isEmpty()) display = name;
        if (display == null || display.isEmpty()) display = latest.getDisplayName();
        title.setText(display);

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        StringBuilder metaText = new StringBuilder();
        metaText.append(scans.size()).append(" read").append(scans.size() != 1 ? "s" : "");
        if (latest.uid != null && !latest.uid.isEmpty()) {
            int colon = latest.uid.indexOf(':');
            metaText.append(" · ").append(colon >= 0 ? latest.uid.substring(colon + 1) : latest.uid);
        }
        if (latest.folderName != null && !latest.folderName.isEmpty()) {
            metaText.append(" · ").append(latest.folderName);
        }
        CardDatabase.Organization org = db.getOrganization(uid);
        if (org != null && !org.tagNames.isEmpty()) {
            metaText.append(" · ");
            for (int i = 0; i < org.tagNames.size(); i++) {
                if (i > 0) metaText.append(", ");
                metaText.append(org.tagNames.get(i));
            }
        }
        metaText.append("\n")
                .append(sdf.format(new Date(scans.get(scans.size() - 1).scanTime)))
                .append(" → ")
                .append(sdf.format(new Date(latest.scanTime)))
                .append("\nTap a read to open it · use ⋮ for actions");
        meta.setText(metaText.toString());
    }

    private void openScan(int position) {
        if (position < 0 || position >= scans.size()) return;
        CardDatabase.CardEntry entry = scans.get(position);
        Card card = cards.get(position);
        if (card == null) {
            Toast.makeText(this, "Cannot open: invalid card data", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, CardActivity.class);
        intent.putExtra("Card", card);
        intent.putExtra("entryId", entry.id);
        intent.putExtra("entryName", entry.getDisplayName());
        intent.putExtra("entryUid", entry.uid);
        startActivity(intent);
    }

    private void showReadMenu(int position, View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, "Rename");
        popup.getMenu().add(0, 2, 0, "Export JSON");
        popup.getMenu().add(0, 3, 0, "Copy JSON");
        popup.getMenu().add(0, 4, 0, "Duplicate");
        popup.getMenu().add(0, 5, 0, "Move to folder");
        popup.getMenu().add(0, 6, 0, "Tags…");
        popup.getMenu().add(0, 7, 0, "Delete…");
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: showRenameDialog(position); return true;
                case 2: exportRead(position); return true;
                case 3: copyRead(position); return true;
                case 4: duplicateRead(position); return true;
                case 5: showMoveDialog(position); return true;
                case 6: showTagsDialog(); return true;
                case 7: showDeleteDialog(position); return true;
            }
            return false;
        });
        popup.show();
    }

    private void showRenameDialog(int position) {
        CardDatabase.CardEntry entry = scans.get(position);
        EditText input = new EditText(this);
        input.setText(entry.getDisplayName());
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("Rename Card")
                .setView(input)
                .setPositiveButton("Rename", (dialog, which) -> {
                    String newName = input.getText().toString().trim();
                    if (newName.isEmpty()) return;
                    name = newName;
                    if (entry.uid != null && !entry.uid.isEmpty()) {
                        db.renameUidGroup(entry.uid, newName);
                    } else {
                        db.renameCard(entry.id, newName);
                    }
                    loadTimeline();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void exportRead(int position) {
        org.json.JSONObject obj = jsonFor(position);
        if (obj == null) {
            Toast.makeText(this, "Cannot export: invalid card data", Toast.LENGTH_SHORT).show();
            return;
        }
        CardDatabase.CardEntry entry = scans.get(position);
        String type = "OPUS".equals(entry.cardType) ? "OPUS" : "MIFARE";
        String code = String.format(Locale.US, "%04X", entry.productCode);
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                .format(new Date(entry.scanTime));
        PendingExport.set(obj.toString());
        saveJsonLauncher.launch(type + "_" + code + "_" + stamp + ".json");
    }

    private void copyRead(int position) {
        org.json.JSONObject obj = jsonFor(position);
        if (obj == null) {
            Toast.makeText(this, "Cannot copy: invalid card data", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("card_json", obj.toString()));
        Toast.makeText(this, "JSON copied", Toast.LENGTH_SHORT).show();
    }

    private void duplicateRead(int position) {
        db.duplicateCard(scans.get(position).id);
        loadTimeline();
        Toast.makeText(this, "Read duplicated", Toast.LENGTH_SHORT).show();
    }

    private void showMoveDialog(int position) {
        CardDatabase.CardEntry entry = scans.get(position);
        List<CardDatabase.Folder> folders = db.getFolders();
        String[] items = new String[folders.size() + 2];
        items[0] = "Unfiled";
        for (int i = 0; i < folders.size(); i++) items[i + 1] = folders.get(i).name;
        items[items.length - 1] = "New folder…";
        new AlertDialog.Builder(this)
                .setTitle("Move card")
                .setItems(items, (dialog, which) -> {
                    if (which == items.length - 1) {
                        createFolderAndMove(entry);
                    } else {
                        long target = which == 0
                                ? CardDatabase.FOLDER_UNFILED
                                : folders.get(which - 1).id;
                        List<CardDatabase.CardEntry> one = new ArrayList<>();
                        one.add(entry);
                        db.moveCards(one, target);
                        loadTimeline();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void createFolderAndMove(CardDatabase.CardEntry entry) {
        EditText input = new EditText(this);
        input.setHint("Folder name");
        new AlertDialog.Builder(this)
                .setTitle("New folder")
                .setView(input)
                .setPositiveButton("Create & move", (dialog, which) -> {
                    String folderName = input.getText().toString().trim();
                    if (folderName.isEmpty()) return;
                    long id = db.createFolder(folderName);
                    if (id > 0) {
                        List<CardDatabase.CardEntry> one = new ArrayList<>();
                        one.add(entry);
                        db.moveCards(one, id);
                        loadTimeline();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTagsDialog() {
        if (uid == null || uid.isEmpty()) {
            Toast.makeText(this, "No serial recorded for this card", Toast.LENGTH_SHORT).show();
            return;
        }
        List<CardDatabase.Tag> tags = db.getTags();
        if (tags.isEmpty()) {
            showCreateTagDialog();
            return;
        }
        List<Long> current = db.getCardTagIds(uid);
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
                    db.setCardTags(uid, ids);
                    updateHeader();
                })
                .setNeutralButton("New tag", (dialog, which) -> showCreateTagDialog())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showCreateTagDialog() {
        EditText input = new EditText(this);
        input.setHint("Tag name");
        new AlertDialog.Builder(this)
                .setTitle("New tag")
                .setView(input)
                .setPositiveButton("Create", (dialog, which) -> {
                    String tagName = input.getText().toString().trim();
                    if (!tagName.isEmpty()) {
                        db.createTag(tagName);
                        showTagsDialog();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDeleteDialog(int position) {
        CardDatabase.CardEntry entry = scans.get(position);
        if (scans.size() == 1) {
            new AlertDialog.Builder(this)
                    .setTitle("Delete read")
                    .setMessage("Delete the only read of this card?")
                    .setPositiveButton("Delete", (dialog, which) -> {
                        db.deleteCard(entry.id);
                        finish();
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        String[] options = {"Delete this read", "Delete all reads"};
        new AlertDialog.Builder(this)
                .setTitle("Delete")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        db.deleteCard(entry.id);
                        loadTimeline();
                    } else {
                        db.deleteCardOrGroup(entry);
                        finish();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private org.json.JSONObject jsonFor(int position) {
        CardDatabase.CardEntry entry = scans.get(position);
        Card card = cards.get(position);
        if (card == null) return null;
        try {
            org.json.JSONObject obj = new org.json.JSONObject(card.rawJson());
            obj.put("name", entry.getDisplayName());
            if (entry.label != null && !entry.label.isEmpty()) {
                obj.put("label", entry.label);
            }
            obj.put("scanTime", entry.scanTime);
            CardDatabase.Organization org = db.getOrganization(entry.uid);
            if (org != null) {
                if (org.folderName != null && !org.folderName.isEmpty()) {
                    obj.put("folder", org.folderName);
                }
                if (!org.tagNames.isEmpty()) {
                    org.json.JSONArray tags = new org.json.JSONArray();
                    for (String tag : org.tagNames) tags.put(tag);
                    obj.put("tags", tags);
                }
            }
            return obj;
        } catch (Exception e) {
            return null;
        }
    }

    private void writePendingExport(Uri uri) {
        if (uri == null) {
            PendingExport.clear();
            return;
        }
        String json = PendingExport.take();
        if (json == null) {
            Toast.makeText(this, "Export cancelled", Toast.LENGTH_SHORT).show();
            return;
        }
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os == null) {
                throw new IOException("Could not open the selected file");
            }
            os.write(json.getBytes(StandardCharsets.UTF_8));
            os.flush();
            Toast.makeText(this, "Saved to selected location", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Save error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private final class TimelineAdapter extends BaseAdapter {
        private final SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);

        @Override public int getCount() { return scans.size(); }

        @Override public Object getItem(int position) { return scans.get(position); }

        @Override public long getItemId(int position) { return scans.get(position).id; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = getLayoutInflater().inflate(R.layout.item_card_timeline, parent, false);
            }
            CardDatabase.CardEntry entry = scans.get(position);
            TextView timeText = view.findViewById(R.id.scanTime);
            TextView productText = view.findViewById(R.id.scanProduct);
            TextView diffText = view.findViewById(R.id.scanDiff);
            ImageView menuIcon = view.findViewById(R.id.timelineMenuIcon);

            String prefix = position == 0
                    ? "Latest · "
                    : "Read " + (scans.size() - position) + " · ";
            timeText.setText(prefix + time.format(new Date(entry.scanTime)));
            String product = entry.productSummary;
            if (product == null || product.isEmpty()) product = entry.productName;
            if (product == null || product.isEmpty()) product = entry.cardType;
            productText.setText(product);

            Card newer = cards.get(position);
            Card older = position + 1 < cards.size() ? cards.get(position + 1) : null;
            List<String> changes = CardDiff.between(older, newer);
            StringBuilder diff = new StringBuilder();
            for (int i = 0; i < changes.size(); i++) {
                if (i > 0) diff.append('\n');
                diff.append(changes.get(i));
            }
            diffText.setText(diff.toString());

            menuIcon.setOnClickListener(v -> showReadMenu(position, v));
            view.setOnLongClickListener(v -> {
                showReadMenu(position, v);
                return true;
            });
            return view;
        }
    }
}
