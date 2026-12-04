package ang3l.opus.decoder;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.NfcA;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Full MIFARE Ultralight occasional-card editor.
 *
 * <p>Every recovered field is editable before the image is written to a UMC
 * or a blank Ultralight.  The encoder is {@link MifareCardCodec}; this class
 * only binds it to the UI and the tag I/O.
 *
 * <p>Pages 0-2 are identity/lock pages and are read-only.  Pages 3-15 are
 * editable: page 3 OTP bitmap, page 4 duplicated 16-bit value, the FixedArea
 * (pages 5-7), and the two trip slots (pages 8-11 and 12-15).
 */
public class WriteCardActivity extends AppCompatActivity implements NfcAdapter.ReaderCallback {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    // UMC Gen4 GTU backdoor commands (CF <pwd> <cmd> [block] [data]).
    private static final int UMC_CMD_UL_ENABLE = 0x69;
    private static final int UMC_CMD_UL_MODE = 0x6A;      // 00 EV1, 01 NTAG, 02 UL-C, 03 UL
    private static final int UMC_CMD_MAX_SECTORS = 0x6B;
    private static final int UMC_CMD_GTU_MODE = 0x32;     // 00 pre-write, 01 restore, 02 off, 03 HS, 04 split
    private static final int UMC_CMD_DUMP_CONFIG = 0xC6;
    private static final int UMC_CMD_READ_BLOCK = 0xCE;
    private static final int UMC_CMD_WRITE_BLOCK = 0xCD;

    private final Map<String, EditText> fields = new HashMap<>();
    private final Map<String, CheckBox> checks = new HashMap<>();

    private LinearLayout content;
    private LinearLayout identityEditContainer;
    private TextView identityView;
    private TextView fixedLegacyView;
    private TextView statusView;
    private TextView slot1DateView;
    private TextView slot2DateView;
    private AutoCompleteTextView productTitleInput;
    private Button resetWriteButton;

    private byte[][] pages = MifareCardCodec.blankPages();
    private byte[][] originalPages = MifareCardCodec.blankPages();
    private boolean waitingForTag = false;
    private boolean reviewPending = false;
    private boolean resetThenWrite = false;
    private boolean writePending = false;
    private volatile boolean skipPage3 = false;
    private boolean settingProduct = false;
    private NfcAdapter adapter;
    private AlertDialog tapDialog;

    // ------------------------------------------------------------------
    // Lifecycle / UI
    // ------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_write_card);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        content = findViewById(R.id.content);
        content.setPadding(dp(12), dp(12), dp(12), dp(12));
        buildUi();
        prefillFromCard();
        if (savedInstanceState != null) restoreState(savedInstanceState);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        for (Map.Entry<String, EditText> entry : fields.entrySet()) {
            outState.putString("field:" + entry.getKey(),
                    entry.getValue().getText().toString());
        }
        for (Map.Entry<String, CheckBox> entry : checks.entrySet()) {
            outState.putBoolean("check:" + entry.getKey(), entry.getValue().isChecked());
        }
        outState.putString("productTitle", productTitleInput.getText().toString());
    }

    /** Restore edits after a rotation or activity recreation. */
    private void restoreState(Bundle state) {
        for (String key : fields.keySet()) {
            String value = state.getString("field:" + key);
            if (value != null) fields.get(key).setText(value);
        }
        for (String key : checks.keySet()) {
            String stateKey = "check:" + key;
            if (state.containsKey(stateKey)) {
                checks.get(key).setChecked(state.getBoolean(stateKey));
            }
        }
        productTitleInput.setText(state.getString("productTitle", ""), false);
        // Rebuild the planned image/preview from the restored fields.
        encodePages();
    }

    private void buildUi() {
        LinearLayout identity = addSection("Identity (pages 0-2)");
        identityView = addText(identity, "", 12, R.color.textSecondary);
        CheckBox umcMode = addCheck(identity, "umcMode",
                "UMC mode: edit identity pages 0-2 and UMC options", false);
        umcMode.setOnCheckedChangeListener((button, checked) -> setUmcExpanded(checked));

        identityEditContainer = new LinearLayout(this);
        identityEditContainer.setOrientation(LinearLayout.VERTICAL);
        identity.addView(identityEditContainer);

        addField(identityEditContainer, "uid", "UID (7 bytes, 14 hex)", "00000000000000", textType(), "00000000000000");
        addField(identityEditContainer, "bcc0", "BCC0 (page 0 byte 3)", "00", textType(), "00");
        addField(identityEditContainer, "bcc1", "BCC1 (page 2 byte 0)", "00", textType(), "00");
        addField(identityEditContainer, "page2Byte1", "Page 2 byte 1 (internal)", "00", textType(), "00");
        addField(identityEditContainer, "lock0", "Lock0 (page 2 byte 2)", "00", textType(), "00");
        addField(identityEditContainer, "lock1", "Lock1 (page 2 byte 3)", "00", textType(), "00");
        addButton(identityEditContainer, "Recalculate BCC0/BCC1", v -> recalcBcc());
        addText(identityEditContainer, "Pages 0-2 are write-protected on a normal "
                + "Ultralight. Enable UMC mode only for a magic/UMC tag; writing "
                + "them on a normal tag can brick it.", 11, R.color.cardHintText);

        addText(identityEditContainer, "UMC options", 12, R.color.textPrimary);
        addField(identityEditContainer, "umcPassword",
                "Backdoor password (current, auth only)", "00000000", textType(), "00000000");
        addText(identityEditContainer, "The password is used to authenticate the "
                + "backdoor; it does not change the card password.", 11, R.color.cardHintText);
        addCheck(identityEditContainer, "shadowMode",
                "Arm shadow after write (ignore gate writes)", false);
        addText(identityEditContainer, "Checked: disarm (32 03) → write → rearm split "
                + "(32 04). Unchecked: disarm → write, leave writable. Reset uses UL C "
                + "(6A 02) + GTU mode 03 and zeroes pages 3-15. Restore mode (32 01) "
                + "returns garbage on 06A0 and is not offered.", 11, R.color.cardHintText);

        TextWatcher idWatcher = new SimpleWatcher(this::refreshIdentitySummary);
        for (String key : new String[]{"uid", "bcc0", "bcc1", "lock0", "lock1"}) {
            EditText field = fields.get(key);
            if (field != null) field.addTextChangedListener(idWatcher);
        }
        setUmcExpanded(false);

        LinearLayout p3 = addSection("Page 3 — ticket bitmap (OTP)");
        addField(p3, "tickets", "Tickets remaining (0-32)", "0-32", numberType(), "0");
        addField(p3, "productTotal", "Product total trips (0 = unknown)", "0", numberType(), "0");
        addCheck(p3, "subscription", "Subscription marker (80000000)", false);
        addCheck(p3, "exhausted", "Exhausted (FFFFFFFF)", false);
        addButton(p3, "Apply ticket fields to page 3", v -> applyPage3());
        addField(p3, "page3Raw", "Page 3 raw (8 hex)", "00000000", textType(), "00000000");
        addCheck(p3, "page3RawMode", "Use raw page 3 (custom/OTP state)", false);
        addText(p3, "Page 3 is OTP: bits can only go 0→1. The writer refuses "
                + "to clear existing bits and skips page 3 in that case.", 11, R.color.cardHintText);

        LinearLayout p4 = addSection("Page 4 — 16-bit value stored twice");
        addField(p4, "page4Value", "Value (4 hex, mirrored to 8 hex)", "0000", textType(), "0000");

        LinearLayout fa = addSection("FixedArea — pages 5-7");
        addField(fa, "faMask", "MasqueCodage (0-F)", "3", textType(), "3");

        addText(fa, "Product title (searchable catalog; optional)", 12, R.color.textSecondary);
        productTitleInput = new AutoCompleteTextView(this);
        productTitleInput.setHint("Type to search a product title");
        productTitleInput.setThreshold(1);
        productTitleInput.setSingleLine(true);
        productTitleInput.setTextSize(14);
        productTitleInput.setTextColor(color(R.color.textPrimary));
        productTitleInput.setBackgroundResource(R.drawable.input_bg);
        productTitleInput.setPadding(dp(8), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(MATCH, dp(40));
        titleLp.bottomMargin = dp(8);
        fa.addView(productTitleInput, titleLp);
        productTitleInput.setOnItemClickListener((parent, view, position, id) -> {
            Object item = parent.getItemAtPosition(position);
            if (!(item instanceof ProductChoice)) return;
            ProductChoice choice = (ProductChoice) item;
            settingProduct = true;
            set("faProduct", String.valueOf(choice.code));
            if (choice.operatorId != 0) set("faOperator", String.valueOf(choice.operatorId));
            int trips = Contract.productTripCountForTitle(choice.name);
            if (trips > 0) set("productTotal", String.valueOf(trips));
            settingProduct = false;
            productTitleInput.setText(choice.label, false);
            productTitleInput.setSelection(productTitleInput.getText().length());
        });

        addField(fa, "faProduct", "NumeroProduit (14-bit, 0-16383)", "e.g. 892", numberType(), "0");
        addField(fa, "faOperator", "Operator ID (8-bit, FA 18-25)", "0-255", numberType(), "0");
        addField(fa, "faNetwork", "Network / seller (6-bit, FA 26-31)", "0-63", numberType(), "0");
        addField(fa, "faDdv", "DDVContract (days since 1997-01-01)", "0", numberType(), "0");
        addField(fa, "faDlu", "DLUContract (days since 1997-01-01)", "0", numberType(), "0");
        addField(fa, "faUnused", "NonUtilise (4-bit, 0-15)", "0", numberType(), "0");
        addField(fa, "faCert", "Certificat (8 hex)", "00000000", textType(), "00000000");
        fixedLegacyView = addText(fa, "", 11, R.color.cardHintText);
        addText(fa, "The numeric product field is always editable; selecting a "
                + "title only fills it. Clearing the title leaves the freeform value.", 11, R.color.cardHintText);

        buildSlotUi("s1", "Trip slot 1 — pages 8-11");
        buildSlotUi("s2", "Trip slot 2 — pages 12-15");

        LinearLayout status = addSection("Preview / write");
        statusView = addText(status, "", 11, R.color.textSecondary);
        addButton(status, "Encode & Write to Tag", v -> {
            if (encodePages()) startReader(false);
        });
        resetWriteButton = addButton(status, "Reset UMC, then write", v -> {
            if (!check("umcMode")) {
                toast("Enable UMC mode first");
                return;
            }
            if (encodePages()) startReader(true);
        });
        resetWriteButton.setVisibility(View.GONE);
        addButton(status, "Clear all fields", v -> clearFields());
    }

    private void buildSlotUi(String prefix, String title) {
        LinearLayout slot = addSection(title);
        addField(slot, prefix + "Prefix", "Prefix (0-63)", "0", numberType(), "0");
        EditText date = addField(slot, prefix + "Date", "Date (days since 1997-01-01)", "0", numberType(), "0");
        TextView dateView = addText(slot, "", 11, R.color.cardHintText);
        if ("s1".equals(prefix)) slot1DateView = dateView; else slot2DateView = dateView;
        date.addTextChangedListener(new SimpleWatcher(() -> updateDateLabel(prefix, dateView)));
        addField(slot, prefix + "Mins0", "Journey time mins0 (0-2047)", "0", numberType(), "0");
        addField(slot, prefix + "Mins1", "Displayed time mins1 (0-2047)", "0", numberType(), "0");
        addField(slot, prefix + "Bus", "Bus / route id (0-511)", "0", numberType(), "0");
        addField(slot, prefix + "Code12", "12-bit code (0-4095)", "0", numberType(), "0");
        addField(slot, prefix + "Code8", "8-bit code (0-255)", "0", numberType(), "0");
        addField(slot, prefix + "Tail10", "p10/p14 tail (4 hex)", "0000", textType(), "0000");
        addField(slot, prefix + "Context", "Validation context (16=normal, 17=transfer, 0=subscription)", "0", numberType(), "0");
        addField(slot, prefix + "Operator", "Trip operator (0-255)", "0", numberType(), "0");
        addField(slot, prefix + "Tail11", "p11/p15 tail (4 hex)", "0000", textType(), "0000");
        addText(slot, "Reserved p10 bits 8-15 and p11 bit 15 are written as 0.",
                11, R.color.cardHintText);
    }

    // ------------------------------------------------------------------
    // Prefill
    // ------------------------------------------------------------------

    private void prefillFromCard() {
        Card card = (Card) getIntent().getSerializableExtra("Card");
        int total = 0;
        if (card != null && card.getRawSerialize() != null) {
            byte[][] parsed = parsePages(card.getRawSerialize());
            if (parsed != null) pages = parsed;
        }
        originalPages = MifareCardCodec.copyPages(pages);
        if (card != null && card.getContract() != null && !card.getContract().isEmpty()) {
            Contract contract = card.getContract().get(0);
            int t = Contract.productTripCountForTitle(contract.getProductName());
            if (t > 0) total = t;
        }
        populateProductChoices();
        prefillFields(total);
    }

    private void populateProductChoices() {
        if (Contract.getProductMap() == null) {
            try {
                Contract.loadProductCodes(this);
            } catch (Exception ignored) {
                // No catalog available: the freeform numeric field still works.
            }
        }
        List<ProductChoice> choices = new ArrayList<>();
        AtlasProductMap map = Contract.getProductMap();
        if (map != null) {
            for (AtlasProductMap.Entry entry : map.entries()) {
                if (!entry.mapped || entry.name == null || entry.name.isEmpty()) continue;
                choices.add(new ProductChoice(entry.code, entry.operatorId, entry.name));
            }
        }
        choices.sort(Comparator
                .comparing((ProductChoice c) -> c.name.toLowerCase(Locale.US))
                .thenComparingInt(c -> c.code)
                .thenComparingInt(c -> c.operatorId));
        ArrayAdapter<ProductChoice> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_dropdown_item_1line, choices);
        productTitleInput.setAdapter(adapter);
    }

    private void prefillFields(int total) {
        setIdentityFields(pages);

        int remaining = MifareCardCodec.decodeRemaining(pages[3], total);
        boolean subscription = isSubscription(pages[3]);
        boolean exhausted = isExhausted(pages[3]);
        set("tickets", String.valueOf(remaining));
        set("productTotal", String.valueOf(total));
        checks.get("subscription").setChecked(subscription);
        checks.get("exhausted").setChecked(exhausted);
        set("page3Raw", MifareCardCodec.hex(pages[3]));
        byte[] helper = MifareCardCodec.encodePage3(
                remaining, total, subscription, exhausted);
        // Preserve non-canonical OTP states (e.g. 00000003) through the raw field.
        checks.get("page3RawMode").setChecked(!Arrays.equals(helper, pages[3]));

        set("page4Value", String.format(Locale.US, "%04X",
                MifareCardCodec.decodePage4Value(pages[4])));

        MifareCardCodec.FixedArea fa = MifareCardCodec.decodeFixedArea(flat(pages, 5, 7));
        set("faMask", String.format(Locale.US, "%X", fa.mask));
        set("faProduct", String.valueOf(fa.product14));
        set("faOperator", String.valueOf(fa.operator8));
        set("faNetwork", String.valueOf(fa.network6));
        set("faDdv", String.valueOf(fa.ddv));
        set("faDlu", String.valueOf(fa.dlu));
        set("faUnused", String.valueOf(fa.unused));
        set("faCert", String.format(Locale.US, "%08X", fa.cert));
        updateFixedLegacy(fa);
        selectProductTitle(fa);

        prefillSlot("s1", 8);
        prefillSlot("s2", 12);
        setUmcExpanded(check("umcMode"));
        updatePreview();
    }

    private void setUmcExpanded(boolean expanded) {
        if (identityEditContainer != null) {
            identityEditContainer.setVisibility(expanded ? View.VISIBLE : View.GONE);
        }
        if (resetWriteButton != null) {
            resetWriteButton.setVisibility(expanded ? View.VISIBLE : View.GONE);
        }
        for (String key : new String[]{"uid", "bcc0", "bcc1",
                "page2Byte1", "lock0", "lock1", "umcPassword"}) {
            EditText field = fields.get(key);
            if (field != null) field.setEnabled(expanded);
        }
    }

    private void recalcBcc() {
        try {
            byte[] uid = MifareCardCodec.bytes(text("uid"));
            if (uid.length != 7) {
                throw new IllegalArgumentException("UID must be 14 hex chars (7 bytes)");
            }
            int bcc0 = 0x88 ^ (uid[0] & 0xFF) ^ (uid[1] & 0xFF) ^ (uid[2] & 0xFF);
            int bcc1 = (uid[3] & 0xFF) ^ (uid[4] & 0xFF) ^ (uid[5] & 0xFF)
                    ^ (uid[6] & 0xFF);
            set("bcc0", String.format(Locale.US, "%02X", bcc0));
            set("bcc1", String.format(Locale.US, "%02X", bcc1));
        } catch (Exception e) {
            toast(e.getMessage() != null ? e.getMessage() : "invalid UID");
        }
    }

    private void prefillSlot(String prefix, int firstPage) {
        MifareCardCodec.TripSlot s = MifareCardCodec.decodeTripSlot(pages, firstPage);
        set(prefix + "Prefix", String.valueOf(s.prefix6));
        set(prefix + "Date", String.valueOf(s.date14));
        set(prefix + "Mins0", String.valueOf(s.mins0));
        set(prefix + "Mins1", String.valueOf(s.mins1));
        set(prefix + "Bus", String.valueOf(s.bus9));
        set(prefix + "Code12", String.valueOf(s.code12));
        set(prefix + "Code8", String.valueOf(s.code8));
        set(prefix + "Tail10", String.format(Locale.US, "%04X", s.tail10));
        set(prefix + "Context", String.valueOf(s.context7));
        set(prefix + "Operator", String.valueOf(s.operator8));
        set(prefix + "Tail11", String.format(Locale.US, "%04X", s.tail11));
        updateDateLabel(prefix, "s1".equals(prefix) ? slot1DateView : slot2DateView);
    }

    private void selectProductTitle(MifareCardCodec.FixedArea fa) {
        AtlasProductMap map = Contract.getProductMap();
        if (map == null) return;
        AtlasProductMap.Lookup lookup = map.lookup(fa.operator8, fa.product14);
        if (lookup.mapped()) {
            productTitleInput.setText(new ProductChoice(
                    fa.product14, fa.operator8, lookup.name).label, false);
        } else {
            productTitleInput.setText("", false);
        }
    }

    // ------------------------------------------------------------------
    // Encode
    // ------------------------------------------------------------------

    private void applyPage3() {
        try {
            int remaining = intVal("tickets", 0, 32);
            int total = intVal("productTotal", 0, 32);
            byte[] page3 = MifareCardCodec.encodePage3(remaining, total,
                    check("subscription"), check("exhausted"));
            set("page3Raw", MifareCardCodec.hex(page3));
            checks.get("page3RawMode").setChecked(false);
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private boolean encodePages() {
        try {
            if (check("umcMode")) {
                byte[] uid = MifareCardCodec.bytes(text("uid"));
                if (uid.length != 7) {
                    throw new IllegalArgumentException("UID must be 14 hex chars (7 bytes)");
                }
                pages[0] = new byte[]{uid[0], uid[1], uid[2], (byte) hexVal("bcc0", 2)};
                pages[1] = new byte[]{uid[3], uid[4], uid[5], uid[6]};
                pages[2] = new byte[]{
                        (byte) hexVal("bcc1", 2),
                        (byte) hexVal("page2Byte1", 2),
                        (byte) hexVal("lock0", 2),
                        (byte) hexVal("lock1", 2)};
            }

            if (check("page3RawMode")) {
                String raw3 = text("page3Raw");
                if (raw3.length() != 8) {
                    throw new IllegalArgumentException("Page 3 raw must be 8 hex chars");
                }
                pages[3] = MifareCardCodec.bytes(raw3);
            } else {
                pages[3] = MifareCardCodec.encodePage3(
                        intVal("tickets", 0, 32),
                        intVal("productTotal", 0, 32),
                        check("subscription"),
                        check("exhausted"));
                set("page3Raw", MifareCardCodec.hex(pages[3]));
            }

            int page4 = hexVal("page4Value", 4);
            pages[4] = MifareCardCodec.encodePage4(page4);

            MifareCardCodec.FixedArea fa = new MifareCardCodec.FixedArea();
            fa.mask = hexVal("faMask", 1);
            fa.product14 = intVal("faProduct", 0, 16383);
            fa.operator8 = intVal("faOperator", 0, 255);
            fa.network6 = intVal("faNetwork", 0, 63);
            fa.ddv = intVal("faDdv", 0, 16383);
            fa.dlu = intVal("faDlu", 0, 16383);
            fa.unused = intVal("faUnused", 0, 15);
            fa.cert = certVal("faCert");
            byte[] fixed = new byte[12];
            MifareCardCodec.encodeFixedArea(fa, fixed);
            for (int i = 0; i < 3; i++) {
                pages[5 + i] = Arrays.copyOfRange(fixed, i * 4, i * 4 + 4);
            }
            updateFixedLegacy(fa);

            encodeSlot("s1", 8);
            encodeSlot("s2", 12);
            updatePreview();
            return true;
        } catch (Exception e) {
            toast(e.getMessage() != null ? e.getMessage() : "encode failed");
            return false;
        }
    }

    private void encodeSlot(String prefix, int firstPage) {
        MifareCardCodec.TripSlot s = new MifareCardCodec.TripSlot();
        MifareCardCodec.TripSlot current = MifareCardCodec.decodeTripSlot(
                originalPages != null ? originalPages : pages, firstPage);
        s.prefix6 = intVal(prefix + "Prefix", 0, 63);
        s.date14 = intVal(prefix + "Date", 0, 16383);
        s.mins0 = intVal(prefix + "Mins0", 0, 2047);
        s.mins1 = intVal(prefix + "Mins1", 0, 2047);
        s.bus9 = intVal(prefix + "Bus", 0, 511);
        s.code12 = intVal(prefix + "Code12", 0, 4095);
        s.code8 = intVal(prefix + "Code8", 0, 255);
        // Reserved bits are not exposed; preserve them from the current image.
        s.reserved8 = current.reserved8;
        s.tail10 = hexVal(prefix + "Tail10", 4);
        s.context7 = intVal(prefix + "Context", 0, 127);
        s.operator8 = intVal(prefix + "Operator", 0, 255);
        s.reserved1 = current.reserved1;
        s.tail11 = hexVal(prefix + "Tail11", 4);
        MifareCardCodec.encodeTripSlot(s, pages, firstPage);
    }

    private void clearFields() {
        byte[][] blank = MifareCardCodec.blankPages();
        for (int i = 0; i < 3; i++) blank[i] = Arrays.copyOf(pages[i], 4);
        pages = blank;
        originalPages = MifareCardCodec.copyPages(blank);
        productTitleInput.setText("", false);
        prefillFields(0);
    }

    // ------------------------------------------------------------------
    // Reader / write
    // ------------------------------------------------------------------

    private void startReader(boolean resetFirst) {
        adapter = NfcAdapter.getDefaultAdapter(this);
        if (adapter == null) {
            toast("NFC not available");
            return;
        }
        reviewPending = false;
        resetThenWrite = resetFirst;
        waitingForTag = true;
        adapter.enableReaderMode(this, this,
                NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null);
        String title;
        String message;
        if (writePending) {
            title = "Tap the card to write";
            message = "Tap the same card again to apply the reviewed write. "
                    + "The write starts immediately on this tap.";
        } else if (resetFirst) {
            title = "Tap the UMC to reset";
            message = "The UMC will be reset to UL C + GTU mode 03 (pages 3-15 "
                    + "zeroed), then the write review opens.";
        } else {
            title = "Tap a card";
            message = "Hold the card you want to write to against the back of the phone.";
        }
        tapDialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setCancelable(true)
                .setOnDismissListener(d -> {
                    tapDialog = null;
                    if (waitingForTag && !reviewPending) cancelWrite();
                })
                .show();
    }

    @Override
    public void onTagDiscovered(Tag tag) {
        if (!waitingForTag || reviewPending) return;

        if (writePending) {
            // The reviewed write runs immediately on this fresh tap; the Tag
            // from the review discovery is no longer valid.
            writePending = false;
            boolean umc = check("umcMode");
            byte[][] existing = null;
            if (!umc) {
                MifareUltralight mifare = MifareUltralight.get(tag);
                if (mifare != null) {
                    try {
                        mifare.connect();
                        existing = readExistingPages(mifare);
                    } catch (Exception ignored) {
                        // The write plan can proceed without the pre-read.
                    } finally {
                        try { mifare.close(); } catch (Exception ignored) {}
                    }
                }
            }
            performWrite(tag, existing);
            return;
        }

        boolean umcMode = check("umcMode");
        if (!umcMode && MifareUltralight.get(tag) == null) {
            runOnUiThread(() -> toast("Not a MIFARE Ultralight tag"));
            cancelWrite();
            return;
        }

        boolean didReset = resetThenWrite;
        resetThenWrite = false;
        if (didReset && !configureUmc(tag)) {
            cancelWrite();
            return;
        }

        byte[][] existingPages = null;
        String readError = null;
        if (!umcMode) {
            // Do not touch the tag with MifareUltralight in UMC mode: the
            // backdoor NfcA path below reads the blocks it needs, and mixing
            // the two techs makes Android drop the tag.
            MifareUltralight mifare = MifareUltralight.get(tag);
            try {
                mifare.connect();
                existingPages = readExistingPages(mifare);
            } catch (Exception e) {
                readError = e.getMessage() != null ? e.getMessage() : "I/O error";
            } finally {
                try { mifare.close(); } catch (Exception ignored) {}
            }
        }

        MifareWritePlan.Result plan = MifareWritePlan.analyze(existingPages, pages);
        if (readError != null) {
            plan.warnings.add(0, "existing card could not be read: " + readError);
        }
        if (check("umcMode")) {
            for (java.util.Iterator<String> it = plan.warnings.iterator(); it.hasNext(); ) {
                if (it.next().startsWith("identity/lock pages 0-2 differ")) it.remove();
            }
            plan.warnings.add("UMC mode: all 16 blocks are written through the "
                    + "Gen4 backdoor; locks are ignored and pages 0-2 can brick "
                    + "a non-UMC tag");
        }
        // A UMC is expected to allow arbitrary page writes; only a normal
        // Ultralight treats page 3 as one-way OTP.
        skipPage3 = !check("umcMode") && otpConflict(existingPages, pages[3]);
        if (skipPage3) {
            plan.warnings.add("page 3 OTP: the planned value clears existing 1 "
                    + "bits; page 3 will be skipped");
        }
        if (didReset) {
            plan.warnings.add(0, "UMC reset ran before this write");
        }

        final byte[][] existing = existingPages;
        final MifareWritePlan.Result result = plan;
        runOnUiThread(() -> {
            // In UMC mode the identity fields are the user's planned values;
            // do not overwrite them with the tag's current UID.
            if (existing != null && !check("umcMode")) setIdentityFields(existing);
            reviewWrite(tag, existing, result);
        });
    }

    private void reviewWrite(Tag tag, byte[][] existing, MifareWritePlan.Result plan) {
        reviewPending = true;
        dismissTapDialog();
        new AlertDialog.Builder(this)
                .setTitle("Review write")
                .setMessage(plan.summary())
                .setPositiveButton("Write", (d, w) -> {
                    writePending = true;
                    startReader(false);
                })
                .setNegativeButton("Cancel", (d, w) -> cancelWrite())
                .setOnCancelListener(d -> cancelWrite())
                .show();
    }

    private void dismissTapDialog() {
        runOnUiThread(() -> {
            if (tapDialog == null) return;
            AlertDialog dialog = tapDialog;
            tapDialog = null;
            dialog.dismiss();
        });
    }

    private void performWrite(Tag tag, byte[][] existing) {
        if (check("umcMode")) {
            performUmcWrite(tag, existing);
            return;
        }

        MifareUltralight mifare = MifareUltralight.get(tag);
        if (mifare == null) {
            finishWrite("Not a MIFARE Ultralight tag");
            return;
        }
        try {
            mifare.connect();
            byte[] p0to3 = mifare.readPages(0);
            if (p0to3 == null || p0to3.length < 16) {
                throw new Exception("short READ for lock bytes");
            }
            byte[] page2 = Arrays.copyOfRange(p0to3, 8, 12);
            boolean[] locked = MifareWritePlan.lockedPages(page2);
            boolean skipPage3Now = otpConflict(existing, pages[3]);
            int written = 0;
            int skipped = 0;
            for (int i = 3; i < 16; i++) {
                if (i < locked.length && locked[i]) {
                    skipped++;
                    continue;
                }
                if (i == 3 && skipPage3Now) {
                    skipped++;
                    continue;
                }
                if (existing != null && i < existing.length
                        && Arrays.equals(existing[i], pages[i])) {
                    continue;
                }
                mifare.writePage(i, pages[i]);
                written++;
            }
            mifare.close();
            finishWrite("Written " + written + " pages"
                    + (skipped > 0 ? ", " + skipped + " skipped" : ""));
        } catch (Exception e) {
            String err = e.getMessage();
            finishWrite("Write failed: " + (err != null ? err : "unknown error"));
        }
    }

    /**
     * UMC path: the card is in UL C / GTU 03, where plain Ultralight
     * writes are ACKed but ignored.  Write all 16 blocks through the Gen4
     * backdoor, preserving the hidden bytes of each block.
     */
    /**
     * UMC write through a temporary UL EV1 mode: the backdoor block loop is
     * unreliable on Android after the UL C mode change, but plain Ultralight
     * writes in UL EV1 mode work.  Switch to UL EV1, write pages 3-15 with
     * MifareUltralight, then restore UL C.
     */
    private void performUmcWrite(Tag tag, byte[][] existing) {
        byte[] pwd = umcPassword();
        try {
            // The 6A mode switch only works after C6 + 69 + reconnect, the
            // same preparation the reset uses.  The switch itself may drop
            // the Android connection while the card re-enumerates.
            try {
                umcSwitchMode(tag, pwd, 0x00); // UL EV1
            } catch (Exception e) {
                Log.w("WriteCard", "6A 00 switch disconnected", e);
            }
            Thread.sleep(200);

            MifareUltralight mifare = MifareUltralight.get(tag);
            if (mifare == null) {
                finishWrite("Not a MIFARE Ultralight tag");
                return;
            }
            for (int attempt = 0; ; attempt++) {
                try {
                    mifare.connect();
                    break;
                } catch (Exception e) {
                    if (attempt >= 2) throw e;
                    Thread.sleep(150);
                }
            }
            int written = 0;
            int skipped = 0;
            for (int page = 3; page < 16; page++) {
                if (existing != null && page < existing.length
                        && Arrays.equals(existing[page], pages[page])) {
                    skipped++;
                    continue;
                }
                mifare.writePage(page, pages[page]);
                written++;
            }

            // Identity pages last.  Page 2 (BCC1/byte1/locks) does not change
            // the UID; pages 1/0 do, and the Android connection may drop after
            // the UID change.  Write page 2, then page 1, then page 0.
            boolean[] idChanged = new boolean[3];
            byte[] current0 = null;
            try {
                current0 = mifare.readPages(0);
            } catch (Exception e) {
                Log.w("WriteCard", "identity pre-read failed", e);
            }
            for (int p = 0; p < 3; p++) {
                idChanged[p] = current0 == null || current0.length < 12
                        || !Arrays.equals(Arrays.copyOfRange(current0, p * 4, p * 4 + 4),
                        pages[p]);
            }
            if (idChanged[0] || idChanged[1] || idChanged[2]) {
                for (int page : new int[]{2, 1, 0}) {
                    if (!idChanged[page]) {
                        skipped++;
                        continue;
                    }
                    try {
                        mifare.writePage(page, pages[page]);
                        written++;
                    } catch (Exception e) {
                        if (page <= 1) {
                            // UID change: the write was sent; the tag may
                            // re-enumerate and drop the connection.
                            written++;
                            Log.w("WriteCard", "identity page " + page
                                    + " disconnected after write", e);
                            break;
                        }
                        throw e;
                    }
                }
            }
            mifare.close();

            // Restore UL C (also may disconnect while re-enumerating).
            try {
                umcSwitchMode(tag, pwd, 0x02);
            } catch (Exception e) {
                Log.w("WriteCard", "6A 02 restore disconnected", e);
            }
            boolean armShadow = check("shadowMode");
            try {
                umcSetGtuMode(tag, pwd, armShadow ? 0x04 : 0x03);
            } catch (Exception e) {
                Log.w("WriteCard", "GTU mode set failed", e);
            }
            finishWrite("UMC: wrote " + written + " pages, " + skipped
                    + " unchanged (UL C restored"
                    + (armShadow ? ", shadow armed" : "") + ")");
        } catch (Exception e) {
            Log.e("WriteCard", "UMC write failed", e);
            finishWrite("UMC write failed: " + e.getMessage());
        }
    }

    /** C6 + 69 + reconnect + 6A mode switch, matching the reset sequence. */
    private void umcSwitchMode(Tag tag, byte[] pwd, int mode) throws IOException {
        NfcA nfcA = NfcA.get(tag);
        if (nfcA == null) throw new IOException("NfcA not available");
        nfcA.connect();
        try {
            byte[] config = umcCommand(nfcA, pwd, UMC_CMD_DUMP_CONFIG, null, null);
            if (config == null || config.length < 8) {
                throw new IOException("UMC not responding (wrong password?)");
            }
            umcCommand(nfcA, pwd, UMC_CMD_UL_ENABLE, null, new byte[]{0x01});
            nfcA = reconnect(tag, nfcA);
            umcCommand(nfcA, pwd, UMC_CMD_GTU_MODE, null, new byte[]{0x03});
            nfcA = reconnect(tag, nfcA);
            umcCommand(nfcA, pwd, UMC_CMD_UL_MODE, null, new byte[]{(byte) mode});
        } finally {
            try { nfcA.close(); } catch (Exception ignored) {}
        }
    }

    /** Set GTU mode 03 (writable) or 04 (split/shadow) with C6 + 69 + reconnect. */
    private void umcSetGtuMode(Tag tag, byte[] pwd, int mode) throws IOException {
        NfcA nfcA = NfcA.get(tag);
        if (nfcA == null) throw new IOException("NfcA not available");
        nfcA.connect();
        try {
            byte[] config = umcCommand(nfcA, pwd, UMC_CMD_DUMP_CONFIG, null, null);
            if (config == null || config.length < 8) {
                throw new IOException("UMC not responding (wrong password?)");
            }
            umcCommand(nfcA, pwd, UMC_CMD_UL_ENABLE, null, new byte[]{0x01});
            nfcA = reconnect(tag, nfcA);
            umcCommand(nfcA, pwd, UMC_CMD_GTU_MODE, null, new byte[]{(byte) mode});
        } finally {
            try { nfcA.close(); } catch (Exception ignored) {}
        }
    }

    /**
     * UMC Gen4 GTU reset to a known-good state:
     * UL C (6A 02), max sectors (6B FB), GTU mode 03, locks cleared and
     * pages 3-15 zeroed through the backdoor.  Restore mode (32 01) is not
     * used because 06A0 cards return garbage data in that mode.
     */
    private boolean configureUmc(Tag tag) {
        // The UMC changes its Ultralight mode/config mid-sequence, which
        // invalidates the Android NfcA connection.  The PM3 re-selects the
        // tag for every backdoor command, so do the same: reconnect after
        // each mode-changing command and retry the whole reset once.
        for (int attempt = 0; attempt < 2; attempt++) {
            NfcA nfcA = NfcA.get(tag);
            if (nfcA == null) return false;
            try {
                nfcA.connect();
                byte[] pwd = umcPassword();
                nfcA = umcPrepare(tag, nfcA, pwd);

                // Clear locks (page 2 bytes 2-3) and zero pages 3-15 while
                // preserving the hidden bytes of each 16-byte block.
                boolean ok = true;
                for (int block = 2; block < 16; block++) {
                    byte[] data = umcReadBlock(nfcA, pwd, block);
                    if (data == null) {
                        ok = false;
                        break;
                    }
                    if (block == 2) {
                        data[2] = 0; // lock0
                        data[3] = 0; // lock1
                    } else {
                        data[0] = 0;
                        data[1] = 0;
                        data[2] = 0;
                        data[3] = 0;
                    }
                    if (!umcWriteBlock(nfcA, pwd, block, data)) {
                        ok = false;
                        break;
                    }
                }
                toast(ok
                        ? "UMC reset OK (UL C, GTU 03, pages 3-15 zeroed)"
                        : "UMC reset incomplete; check the backdoor password");
                return ok;
            } catch (Exception e) {
                Log.e("WriteCard", "UMC reset failed (attempt " + attempt + ")", e);
                if (attempt == 1) {
                    toast("UMC reset failed: " + e.getMessage());
                    return false;
                }
            } finally {
                try { nfcA.close(); } catch (Exception ignored) {}
            }
        }
        return false;
    }

    /** Close, pause, and re-select the tag after a UMC mode change. */
    private NfcA reconnect(Tag tag, NfcA old) throws IOException {
        try { old.close(); } catch (Exception ignored) {}
        try {
            Thread.sleep(80);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        NfcA fresh = NfcA.get(tag);
        if (fresh == null) throw new IOException("NfcA not available");
        fresh.connect();
        return fresh;
    }

    /**
     * Put the UMC backdoor into the same known state the reset uses:
     * C6 then UL enable on the same connection, then UL C, max sectors and
     * GTU mode 03 with a reconnect after each.  CE/CD are only reliable after
     * this preparation.
     */
    private NfcA umcPrepare(Tag tag, NfcA nfcA, byte[] pwd) throws IOException {
        byte[] config = umcCommand(nfcA, pwd, UMC_CMD_DUMP_CONFIG, null, null);
        if (config == null || config.length < 8) {
            throw new IOException("UMC backdoor not responding (wrong password?)");
        }
        // Do not reconnect between C6 and 69: the backdoor session is
        // established by C6 and 69 on the same connection.
        umcCommand(nfcA, pwd, UMC_CMD_UL_ENABLE, null, new byte[]{0x01});
        nfcA = reconnect(tag, nfcA);
        umcCommand(nfcA, pwd, UMC_CMD_UL_MODE, null, new byte[]{0x02}); // UL C
        nfcA = reconnect(tag, nfcA);
        umcCommand(nfcA, pwd, UMC_CMD_MAX_SECTORS, null, new byte[]{(byte) 0xFB});
        nfcA = reconnect(tag, nfcA);
        umcCommand(nfcA, pwd, UMC_CMD_GTU_MODE, null, new byte[]{0x03}); // writes enabled
        nfcA = reconnect(tag, nfcA);
        return nfcA;
    }

    private byte[] umcPassword() {
        String pwd = text("umcPassword");
        if (pwd.length() != 8) pwd = "00000000";
        return MifareCardCodec.bytes(pwd);
    }

    /** Build CF <pwd> <cmd> [block] [data] with CRC-A and transceive it. */
    private byte[] umcCommand(NfcA nfcA, byte[] pwd, int cmd, Integer block,
                              byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xCF);
        out.write(pwd);
        out.write(cmd);
        if (block != null) out.write(block);
        if (data != null) out.write(data);
        byte[] frame = MifareCardCodec.withCrc(out.toByteArray());
        Log.d("WriteCard", "UMC cmd=0x" + Integer.toHexString(cmd)
                + " block=" + block + " len=" + frame.length);
        return nfcA.transceive(frame);
    }

    private byte[] umcReadBlock(NfcA nfcA, byte[] pwd, int block) throws IOException {
        byte[] resp = umcCommand(nfcA, pwd, UMC_CMD_READ_BLOCK, block, null);
        if (resp == null || resp.length < 16) return null;
        return Arrays.copyOf(resp, 16);
    }

    private boolean umcWriteBlock(NfcA nfcA, byte[] pwd, int block, byte[] data)
            throws IOException {
        byte[] resp = umcCommand(nfcA, pwd, UMC_CMD_WRITE_BLOCK, block, data);
        return resp != null && resp.length >= 2
                && (resp[0] & 0xFF) == 0x90 && (resp[1] & 0xFF) == 0x00;
    }

    private static byte[][] readExistingPages(MifareUltralight mifare) throws Exception {
        byte[][] out = new byte[16][4];
        for (int page = 0; page < 16; page += 4) {
            byte[] chunk = mifare.readPages(page);
            if (chunk == null || chunk.length < 16) {
                throw new Exception("short READ at page " + page);
            }
            for (int i = 0; i < 4; i++) {
                out[page + i] = Arrays.copyOfRange(chunk, i * 4, i * 4 + 4);
            }
        }
        return out;
    }

    private void finishWrite(String message) {
        waitingForTag = false;
        reviewPending = false;
        dismissTapDialog();
        try {
            NfcAdapter nfc = NfcAdapter.getDefaultAdapter(this);
            if (nfc != null) nfc.disableReaderMode(this);
        } catch (Exception ignored) {}
        runOnUiThread(() -> toast(message));
    }

    private void cancelWrite() {
        waitingForTag = false;
        reviewPending = false;
        dismissTapDialog();
        try {
            NfcAdapter nfc = NfcAdapter.getDefaultAdapter(this);
            if (nfc != null) nfc.disableReaderMode(this);
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------
    // Status / preview
    // ------------------------------------------------------------------

    private void setIdentityFields(byte[][] source) {
        if (source == null || source.length < 3) return;
        byte[] uid = AtlasFiles.mifareUid(source);
        set("uid", uid == null ? "00000000000000" : MifareCardCodec.hex(uid));
        set("bcc0", String.format(Locale.US, "%02X", source[0][3] & 0xFF));
        set("bcc1", String.format(Locale.US, "%02X", source[2][0] & 0xFF));
        set("page2Byte1", String.format(Locale.US, "%02X", source[2][1] & 0xFF));
        set("lock0", String.format(Locale.US, "%02X", source[2][2] & 0xFF));
        set("lock1", String.format(Locale.US, "%02X", source[2][3] & 0xFF));
        refreshIdentitySummary();
    }

    private void refreshIdentitySummary() {
        if (identityView == null) return;
        String uidHex = text("uid");
        String bcc0 = text("bcc0");
        String bcc1 = text("bcc1");
        boolean bcc0Ok = false;
        boolean bcc1Ok = false;
        try {
            byte[] uid = MifareCardCodec.bytes(uidHex);
            if (uid.length == 7) {
                int b0 = 0x88 ^ (uid[0] & 0xFF) ^ (uid[1] & 0xFF) ^ (uid[2] & 0xFF);
                int b1 = (uid[3] & 0xFF) ^ (uid[4] & 0xFF) ^ (uid[5] & 0xFF)
                        ^ (uid[6] & 0xFF);
                bcc0Ok = Integer.parseInt(bcc0, 16) == b0;
                bcc1Ok = Integer.parseInt(bcc1, 16) == b1;
            }
        } catch (Exception ignored) {
            // Incomplete edit: keep both flags false.
        }
        boolean[] locked = AtlasFiles.mifareLockedPages(new byte[]{
                0, 0, (byte) parseHexByte(text("lock0")), (byte) parseHexByte(text("lock1"))});
        StringBuilder lockText = new StringBuilder();
        for (int i = 0; i < locked.length; i++) {
            if (!locked[i]) continue;
            if (lockText.length() > 0) lockText.append(", ");
            lockText.append(i);
        }
        identityView.setText("UID: " + uidHex
                + "\nBCC0: " + (bcc0Ok ? "OK" : "MISMATCH")
                + "   BCC1: " + (bcc1Ok ? "OK" : "MISMATCH")
                + "\nLocked pages: " + (lockText.length() == 0 ? "none" : lockText));
    }

    private static int parseHexByte(String value) {
        try {
            return Integer.parseInt(value, 16) & 0xFF;
        } catch (Exception e) {
            return 0;
        }
    }

    private void updateFixedLegacy(MifareCardCodec.FixedArea fa) {
        if (fixedLegacyView == null) return;
        fixedLegacyView.setText(String.format(Locale.US,
                "Legacy view: network=%d, BitTest=%d, seller=%d, app16=%04X",
                fa.legacyNetwork6(), fa.bitTest(), fa.seller7(), fa.legacyProduct16()));
    }

    private void updatePreview() {
        if (statusView == null) return;
        statusView.setText("Planned pages 3-15:\n"
                + MifareCardCodec.pagesHex(pages, 3, 15));
    }

    private void updateDateLabel(String prefix, TextView view) {
        if (view == null) return;
        try {
            int days = Integer.parseInt(text(prefix + "Date"));
            int mins = Integer.parseInt(text(prefix + "Mins1"));
            Calendar c = Utils.intToDateTime(days, mins);
            view.setText("→ " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                    .format(c.getTime()));
        } catch (Exception e) {
            view.setText("");
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static boolean otpConflict(byte[][] existing, byte[] planned) {
        if (existing == null || existing.length < 4 || existing[3] == null) return false;
        for (int i = 0; i < 4; i++) {
            if ((existing[3][i] & planned[i]) != existing[3][i]) return true;
        }
        return false;
    }

    private static boolean isSubscription(byte[] page3) {
        return (page3[0] & 0xFF) == 0x80
                && page3[1] == 0 && page3[2] == 0 && page3[3] == 0;
    }

    private static boolean isExhausted(byte[] page3) {
        return (page3[0] & page3[1] & page3[2] & page3[3]) == 0xFF;
    }

    private static byte[][] parsePages(String xml) {
        byte[][] out = MifareCardCodec.blankPages();
        Matcher m = Pattern.compile("index=\"(\\d+)\"[^>]*>([0-9A-Fa-f]{8})<")
                .matcher(xml);
        boolean any = false;
        while (m.find()) {
            int index = Integer.parseInt(m.group(1));
            if (index >= 0 && index < MifareCardCodec.PAGE_COUNT) {
                out[index] = MifareCardCodec.bytes(m.group(2));
                any = true;
            }
        }
        return any ? out : null;
    }

    private static byte[] flat(byte[][] source, int from, int to) {
        byte[] out = new byte[(to - from + 1) * 4];
        for (int i = from; i <= to; i++) {
            System.arraycopy(source[i], 0, out, (i - from) * 4, 4);
        }
        return out;
    }

    private String text(String key) {
        EditText field = fields.get(key);
        return field == null ? "" : field.getText().toString().trim();
    }

    private void set(String key, String value) {
        EditText field = fields.get(key);
        if (field != null) field.setText(value);
    }

    private void set(String key, int value) {
        set(key, String.valueOf(value));
    }

    private boolean check(String key) {
        CheckBox box = checks.get(key);
        return box != null && box.isChecked();
    }

    private int intVal(String key, int min, int max) {
        String value = text(key);
        int parsed = value.isEmpty() ? 0 : Integer.parseInt(value);
        if (parsed < min || parsed > max) {
            throw new IllegalArgumentException(key + " must be " + min + ".." + max);
        }
        return parsed;
    }

    private int hexVal(String key, int digits) {
        String value = text(key);
        if (value.isEmpty()) return 0;
        if (value.length() != digits) {
            throw new IllegalArgumentException(key + " must be " + digits + " hex chars");
        }
        return Integer.parseInt(value, 16);
    }

    private int certVal(String key) {
        String value = text(key);
        if (value.isEmpty()) return 0;
        if (value.length() != 8) {
            throw new IllegalArgumentException(key + " must be 8 hex chars");
        }
        return (int) Long.parseLong(value, 16);
    }

    private void toast(String message) {
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
    }

    private int color(int id) {
        return ContextCompat.getColor(this, id);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private static int numberType() {
        return InputType.TYPE_CLASS_NUMBER;
    }

    private static int textType() {
        return InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
    }

    private LinearLayout addSection(String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(color(R.color.surface));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(12);
        content.addView(card, lp);

        TextView header = new TextView(this);
        header.setText(title);
        header.setTextSize(16);
        header.setTextColor(color(R.color.textPrimary));
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setPadding(0, 0, 0, dp(8));
        card.addView(header);
        return card;
    }

    private EditText addField(LinearLayout parent, String key, String label,
                              String hint, int inputType, String value) {
        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextSize(12);
        labelView.setTextColor(color(R.color.textSecondary));
        labelView.setPadding(0, 0, 0, dp(4));
        parent.addView(labelView);

        EditText field = new EditText(this);
        field.setHint(hint);
        field.setInputType(inputType);
        field.setText(value);
        field.setSingleLine(true);
        field.setTextSize(14);
        field.setTextColor(color(R.color.textPrimary));
        field.setBackgroundResource(R.drawable.input_bg);
        field.setPadding(dp(8), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(40));
        lp.bottomMargin = dp(8);
        parent.addView(field, lp);
        fields.put(key, field);

        if ("faProduct".equals(key)) {
            field.addTextChangedListener(new SimpleWatcher(() -> {
                if (settingProduct) return;
                productTitleInput.setText("", false);
            }));
        }
        return field;
    }

    private CheckBox addCheck(LinearLayout parent, String key, String label, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(label);
        box.setTextColor(color(R.color.textPrimary));
        box.setChecked(checked);
        parent.addView(box);
        checks.put(key, box);
        return box;
    }

    private Button addButton(LinearLayout parent, String text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(48));
        lp.bottomMargin = dp(8);
        parent.addView(button, lp);
        return button;
    }

    private TextView addText(LinearLayout parent, String text, int size, int colorId) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color(colorId));
        view.setPadding(0, dp(2), 0, dp(4));
        parent.addView(view);
        return view;
    }

    private static final class ProductChoice {
        final int code;
        final int operatorId;
        final String name;
        final String label;

        ProductChoice(int code, int operatorId, String name) {
            this.code = code;
            this.operatorId = operatorId;
            this.name = name;
            this.label = String.format(Locale.US, "%s  [0x%04X%s]",
                    name, code, operatorId == 0 ? "" : ", op " + operatorId);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final class SimpleWatcher implements TextWatcher {
        private final Runnable action;

        SimpleWatcher(Runnable action) {
            this.action = action;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            action.run();
        }
    }
}
