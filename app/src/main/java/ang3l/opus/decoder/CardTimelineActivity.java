package ang3l.opus.decoder;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Scan history of one physical card, newest first, with a semantic diff
 * against the previous scan.
 */
public class CardTimelineActivity extends AppCompatActivity {
    public static final String EXTRA_UID = "uid";
    public static final String EXTRA_NAME = "name";

    private final List<CardDatabase.CardEntry> scans = new ArrayList<>();
    private final List<Card> cards = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_card_timeline);
        Utils.applySystemBarInsets(this);
        Contract.loadProductCodes(this);

        String uid = getIntent().getStringExtra(EXTRA_UID);
        String name = getIntent().getStringExtra(EXTRA_NAME);
        CardDatabase db = CardDatabase.getInstance(this);
        scans.addAll(db.getScansForUid(uid));

        TextView title = findViewById(R.id.timelineName);
        TextView meta = findViewById(R.id.timelineMeta);
        TextView empty = findViewById(R.id.timelineEmpty);
        ListView list = findViewById(R.id.timelineList);

        if (scans.isEmpty()) {
            title.setText(name == null || name.isEmpty() ? "Card timeline" : name);
            meta.setText("No scans");
            empty.setVisibility(View.VISIBLE);
            list.setVisibility(View.GONE);
            return;
        }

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

        CardDatabase.CardEntry latest = scans.get(0);
        String display = name;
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
        metaText.append("\n")
                .append(sdf.format(new Date(scans.get(scans.size() - 1).scanTime)))
                .append(" → ")
                .append(sdf.format(new Date(latest.scanTime)))
                .append("\nTap a read to open it");
        meta.setText(metaText.toString());

        list.setAdapter(new TimelineAdapter());
        list.setOnItemClickListener((parent, view, position, id) -> openScan(position));
        empty.setVisibility(View.GONE);
        list.setVisibility(View.VISIBLE);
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
            return view;
        }
    }
}
