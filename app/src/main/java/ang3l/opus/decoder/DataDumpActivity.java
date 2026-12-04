package ang3l.opus.decoder;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Single card-data screen for physical OPUS and MIFARE cards.
 *
 * <p>It replaces the old "Show All Data" screen and the separate ATLAS view.
 * The summary stays visible; the detailed decoder report is split into
 * collapsible sections so the screen is usable on a phone.
 */
public class DataDumpActivity extends AppCompatActivity {
    public static final String TAG = "CardData";

    private Card m_Card;
    private String m_FullReport;
    private ActivityResultLauncher<String> m_SaveJsonLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_data_dump);
        Utils.applySystemBarInsets(this);
        Contract.loadProductCodes(this);
        m_SaveJsonLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/json"),
                uri -> writePendingExport(uri));

        m_Card = (Card) getIntent().getSerializableExtra("Card");
        TextView summary = findViewById(R.id.cardSummary);
        LinearLayout sectionList = findViewById(R.id.sectionList);
        if (m_Card == null) {
            summary.setText("No card supplied.");
            return;
        }

        summary.setText(buildSummary(m_Card));
        summary.setTextIsSelectable(true);

        m_FullReport = buildFullReport(m_Card);

        List<AtlasReport.Section> sections = AtlasReport.sections(m_Card);
        for (AtlasReport.Section section : sections) {
            addSection(sectionList, section.title, section.body);
        }
        addSection(sectionList, "Raw card data", nullToEmpty(m_Card.getRawSerialize()));

        Button copyButton = findViewById(R.id.copyButton);
        copyButton.setOnClickListener(v -> copyText("card_report", m_FullReport));

        Button copyJsonButton = findViewById(R.id.copyJsonButton);
        copyJsonButton.setOnClickListener(v -> {
            try {
                copyText("card_json", m_Card.rawJson());
            } catch (Exception e) {
                Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        Button saveJsonButton = findViewById(R.id.saveJsonButton);
        saveJsonButton.setOnClickListener(v -> saveJson());

        Button writeButton = findViewById(R.id.writeButton);
        if (m_Card.getType() == Card.CardType.OPUS) {
            writeButton.setVisibility(View.GONE);
        } else {
            writeButton.setOnClickListener(v -> {
                Intent intent = new Intent(this, WriteCardActivity.class);
                intent.putExtra("Card", m_Card);
                startActivity(intent);
            });
        }
    }

    private String buildFullReport(Card card) {
        return AtlasReport.fullReport(card)
                + "\n## Raw card data\n"
                + nullToEmpty(card.getRawSerialize()).trim() + "\n";
    }

    private String buildSummary(Card card) {
        StringBuilder sb = new StringBuilder();
        sb.append(card.getType() == Card.CardType.OPUS
                ? "OPUS card" : "MIFARE Ultralight card").append('\n');

        ArrayList<Contract> contracts = card.getContract();
        Contract first = contracts == null || contracts.isEmpty() ? null : contracts.get(0);
        if (first != null) {
            sb.append(first.getProductName())
                    .append("  ·  code 0x")
                    .append(String.format(Locale.US, "%04X", first.getProductLookupCode()))
                    .append('\n');
            sb.append("operator ").append(first.getProductOperatorId())
                    .append("  ·  tickets ").append(first.getNbTicket())
                    .append("  ·  ").append(first.isValid() ? "valid" : "invalid")
                    .append('\n');
        } else {
            sb.append("no contract record\n");
        }

        byte[] uid = card.getUid();
        if (uid != null && uid.length > 0) {
            sb.append("UID ").append(AtlasCatalog.hex(uid));
            if (card.getType() == Card.CardType.OCCASIONNELLE) {
                sb.append("  ·  BCC0 ")
                        .append(card.isUidBcc0Valid() ? "OK" : "MISMATCH")
                        .append("  ·  BCC1 ")
                        .append(card.isUidBcc1Valid() ? "OK" : "MISMATCH");
            }
            sb.append('\n');
        }

        if (card.getExpirationDate() != null) {
            sb.append("expires ")
                    .append(Utils.DateToStringNumber(card.getExpirationDate()))
                    .append('\n');
        }

        int contractCount = contracts == null ? 0 : contracts.size();
        int tripCount = card.getTrip() == null ? 0 : card.getTrip().size();
        sb.append(contractCount).append(" contract(s)  ·  ")
                .append(tripCount).append(" trip(s)\n\n");
        sb.append("Tap a section to expand it. Copy report copies everything.");
        return sb.toString();
    }

    private void addSection(LinearLayout parent, String title, String body) {
        if (body == null || body.trim().isEmpty()) return;

        TextView header = new TextView(this);
        header.setText("▸  " + title);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        header.setTypeface(null, Typeface.BOLD);
        header.setTextColor(ContextCompat.getColor(this, R.color.textPrimary));
        header.setBackgroundColor(ContextCompat.getColor(this, R.color.surfaceLight));
        header.setPadding(dp(12), dp(12), dp(12), dp(12));
        header.setMinHeight(dp(48));
        header.setClickable(true);
        header.setFocusable(true);
        header.setContentDescription(title + ", tap to expand");

        TextView content = new TextView(this);
        content.setText(body.trim());
        content.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        content.setTypeface(Typeface.MONOSPACE);
        content.setLineSpacing(dp(3), 1f);
        content.setTextColor(ContextCompat.getColor(this, R.color.dumpText));
        content.setBackgroundColor(ContextCompat.getColor(this, R.color.dumpBackground));
        content.setPadding(dp(12), dp(4), dp(12), dp(12));
        content.setTextIsSelectable(true);
        content.setVisibility(View.GONE);

        header.setOnClickListener(v -> {
            boolean show = content.getVisibility() != View.VISIBLE;
            content.setVisibility(show ? View.VISIBLE : View.GONE);
            header.setText((show ? "▾  " : "▸  ") + title);
            header.setContentDescription(title + (show ? ", tap to collapse" : ", tap to expand"));
        });

        parent.addView(header);
        parent.addView(content);

        View divider = new View(this);
        divider.setBackgroundColor(ContextCompat.getColor(this, R.color.cardDivider));
        parent.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private void copyText(String label, String text) {
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
        Toast.makeText(this, "Copied!", Toast.LENGTH_SHORT).show();
    }

    private void saveJson() {
        try {
            String json = m_Card.rawJson();
            String uid = getIntent().getStringExtra("entryUid");
            if (uid != null && !uid.isEmpty()) {
                CardDatabase.Organization org =
                        CardDatabase.getInstance(this).getOrganization(uid);
                if (org != null) {
                    org.json.JSONObject obj = new org.json.JSONObject(json);
                    if (org.folderName != null && !org.folderName.isEmpty()) {
                        obj.put("folder", org.folderName);
                    }
                    if (!org.tagNames.isEmpty()) {
                        org.json.JSONArray tags = new org.json.JSONArray();
                        for (String tag : org.tagNames) tags.put(tag);
                        obj.put("tags", tags);
                    }
                    json = obj.toString(2);
                }
            }
            String type = m_Card.getType() == Card.CardType.OPUS ? "OPUS" : "MIFARE";
            String code = String.format(Locale.US, "%04X", m_Card.getProductCode());
            SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
            String filename = type + "_" + code + "_" + sdf.format(new Date()) + ".json";

            PendingExport.set(json);
            m_SaveJsonLauncher.launch(filename);
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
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
                throw new java.io.IOException("Could not open the selected file");
            }
            os.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            os.flush();
            Toast.makeText(this, "Saved to selected location", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Save error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
