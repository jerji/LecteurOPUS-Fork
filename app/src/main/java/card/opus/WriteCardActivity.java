package card.opus;

import android.app.AlertDialog;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.NfcA;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

import androidx.appcompat.app.AppCompatActivity;

public class WriteCardActivity extends AppCompatActivity implements NfcAdapter.ReaderCallback {

    // Spirtech FixedArea fields
    private EditText productCodeInput;
    private EditText operatorInput;
    private EditText ticketsInput;
    private CheckBox subscriptionCheck;
    private EditText maskInput;
    private EditText networkInput;
    private EditText exploitInput;
    private EditText ddvInput;
    private EditText dluInput;
    private EditText certInput;
    private EditText umcPasswordInput;
    private CheckBox restoreModeCheck;

    private boolean waitingForTag = false;
    private boolean reviewPending = false;
    private byte[][] pages = new byte[16][4];

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_write_card);

        for (int i = 0; i < 16; i++) Arrays.fill(pages[i], (byte) 0);

        // Find views
        productCodeInput = findViewById(R.id.productCodeInput);
        operatorInput = findViewById(R.id.operatorInput);
        ticketsInput = findViewById(R.id.ticketsInput);
        subscriptionCheck = findViewById(R.id.subscriptionCheck);
        maskInput = findViewById(R.id.maskInput);
        networkInput = findViewById(R.id.networkInput);
        exploitInput = findViewById(R.id.exploitInput);
        ddvInput = findViewById(R.id.ddvInput);
        dluInput = findViewById(R.id.dluInput);
        certInput = findViewById(R.id.certInput);
        umcPasswordInput = findViewById(R.id.umcPasswordInput);
        restoreModeCheck = findViewById(R.id.restoreModeCheck);

        Button writeBtn = findViewById(R.id.writeBtn);
        Button resetBtn = findViewById(R.id.resetBtn);

        writeBtn.setOnClickListener(v -> {
            if (!encodePages()) return;
            waitingForTag = true;
            NfcAdapter adapter = NfcAdapter.getDefaultAdapter(this);
            if (adapter != null) {
                adapter.enableReaderMode(this, this,
                        NfcAdapter.FLAG_READER_NFC_A |
                        NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null);

                AlertDialog.Builder builder = new AlertDialog.Builder(this);
                builder.setTitle("Tap a card");
                builder.setMessage("Hold the card you want to write to against the back of the phone.");
                builder.setCancelable(true);
                builder.setOnDismissListener(d -> {
                    if (waitingForTag) {
                        waitingForTag = false;
                        try { adapter.disableReaderMode(this); } catch (Exception ignored) {}
                    }
                });
                builder.show();
            } else {
                Toast.makeText(this, "NFC not available", Toast.LENGTH_SHORT).show();
            }
        });

        resetBtn.setOnClickListener(v -> {
            productCodeInput.setText("0000");
            operatorInput.setText("0");
            ticketsInput.setText("0");
            subscriptionCheck.setChecked(false);
            maskInput.setText("3");
            networkInput.setText("1");
            exploitInput.setText("0");
            ddvInput.setText("0");
            dluInput.setText("0");
            certInput.setText("0");
        });

        prefillFromCard();
    }

    private void prefillFromCard() {
        Card card = (Card) getIntent().getSerializableExtra("Card");
        if (card == null || card.getContract() == null || card.getContract().size() == 0) return;

        Contract c = card.getContract().get(0);
        productCodeInput.setText(String.format("%04X", c.getProductCode()));
        operatorInput.setText(String.valueOf(c.getOperatorId()));
        ticketsInput.setText(String.valueOf(c.getNbTicket()));
        subscriptionCheck.setChecked(c.isSubscription());

        // Also try to read the raw serialized XML for FixedArea fields
        String raw = card.getRawSerialize();
        if (raw != null && raw.contains("<Mifare>")) {
            try {
                java.io.ByteArrayInputStream bais = new java.io.ByteArrayInputStream(raw.getBytes("UTF-8"));
                javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
                javax.xml.parsers.DocumentBuilder builder = factory.newDocumentBuilder();
                org.w3c.dom.Document doc = builder.parse(bais);
                org.w3c.dom.NodeList list = doc.getElementsByTagName("List");
                byte[] fixedArea = new byte[12];
                for (int i = 0; i < list.getLength(); i++) {
                    String idxStr = list.item(i).getAttributes().getNamedItem("index").getNodeValue();
                    int idx = Integer.parseInt(idxStr);
                    if (idx >= 5 && idx <= 7) {
                        String hex = list.item(i).getTextContent().trim();
                        byte[] pageData = hexStringToBytes(hex);
                        System.arraycopy(pageData, 0, fixedArea, (idx - 5) * 4, 4);
                    }
                }
                decodeFixedArea(fixedArea);
            } catch (Exception ignored) {}
        }
    }

    private void decodeFixedArea(byte[] data12) {
        int offset = 0;
        // Field 1: NumeroMasqueCodage (4 bits)
        int mask = bytesToInt(data12, offset, 4); offset += 4;
        maskInput.setText(String.format("%X", mask));

        // Field 2: NumeroProduit (14 bits) - skip, already set from productCodeInput
        offset += 14;

        // Field 3: ReseauTransportProduit (6 bits)
        int network = bytesToInt(data12, offset, 6); offset += 6;
        networkInput.setText(String.valueOf(network));

        // Field 4: BitTest (1 bit) - skip
        offset += 1;

        // Field 5: NumeroExploitantVendeur (7 bits)
        int exploit = bytesToInt(data12, offset, 7); offset += 7;
        exploitInput.setText(String.valueOf(exploit));

        // Field 6: DDVContract (14 bits)
        int ddv = bytesToInt(data12, offset, 14); offset += 14;
        if (ddv > 0) ddvInput.setText("" + ddv);

        // Field 7: DLUContract (14 bits)
        int dlu = bytesToInt(data12, offset, 14); offset += 14;
        if (dlu > 0) dluInput.setText("" + dlu);

        // Field 8: NonUtilise (4 bits) - skip
        offset += 4;

        // Field 9: Certificat (32 bits)
        int cert = bytesToInt(data12, offset, 32);
        certInput.setText(String.valueOf(cert));
    }

    // ---- Spirtech bit encoding ----
    private boolean encodePages() {
        for (int i = 3; i < 16; i++) Arrays.fill(pages[i], (byte) 0);

        try {
            // Page 3: Ticket bitmap
            int tickets = Integer.parseInt(ticketsInput.getText().toString().trim());
            if (tickets < 0 || tickets > 255) {
                Toast.makeText(this, "Tickets must be 0-255", Toast.LENGTH_SHORT).show();
                return false;
            }
            if (subscriptionCheck.isChecked()) {
                pages[3][0] = (byte) 0x80; // "subscription" marker
                pages[4][1] = (byte) (pages[4][1] | 0x01);
                pages[10][0] = 0x01;
            } else if (tickets == 0) {
                pages[3][0] = (byte) 0xFF; // all tickets used
            } else {
                for (int b = 31; b > 31 - tickets; b--) {
                    byte[] p3 = pages[3];
                    int bitPos = b;
                    p3[3 - bitPos/8] |= (byte) (1 << (bitPos % 8));
                }
            }

            // === Encode FixedArea (pages 5-7) using Spirtech bit layout ===
            byte[] fixedArea = new byte[12];
            int offset = 0;

            // Field 1: NumeroMasqueCodage (4 bits)
            int mask = Integer.parseInt(maskInput.getText().toString().trim(), 16);
            encodeBits(fixedArea, offset, 4, mask); offset += 4;

            // Field 2: NumeroProduit (14 bits)
            String pcStr = productCodeInput.getText().toString().trim();
            if (pcStr.length() != 4) {
                Toast.makeText(this, "Product code must be 4 hex chars", Toast.LENGTH_SHORT).show();
                return false;
            }
            int productCode = Integer.parseInt(pcStr, 16);
            encodeBits(fixedArea, offset, 14, productCode); offset += 14;

            // Field 3: ReseauTransportProduit (6 bits)
            int network = Integer.parseInt(networkInput.getText().toString().trim());
            encodeBits(fixedArea, offset, 6, network); offset += 6;

            // Field 4: BitTest (1 bit) - always 0
            encodeBits(fixedArea, offset, 1, 0); offset += 1;

            // Field 5: NumeroExploitantVendeur (7 bits)
            int exploit = Integer.parseInt(exploitInput.getText().toString().trim());
            encodeBits(fixedArea, offset, 7, exploit); offset += 7;

            // Field 6: DDVContract (14 bits) - days since 1997-01-01
            String ddvStr = ddvInput.getText().toString().trim();
            int ddv = !ddvStr.isEmpty() ? Integer.parseInt(ddvStr) : 0;
            encodeBits(fixedArea, offset, 14, ddv); offset += 14;

            // Field 7: DLUContract (14 bits)
            String dluStr = dluInput.getText().toString().trim();
            int dlu = !dluStr.isEmpty() ? Integer.parseInt(dluStr) : 0;
            encodeBits(fixedArea, offset, 14, dlu); offset += 14;

            // Field 8: NonUtilise (4 bits) - always 0
            encodeBits(fixedArea, offset, 4, 0); offset += 4;

            // Field 9: Certificat (32 bits)
            String certStr = certInput.getText().toString().trim();
            int cert = !certStr.isEmpty() ? Integer.parseInt(certStr) : 0;
            encodeBits(fixedArea, offset, 32, cert);

            // Copy FixedArea into pages 5, 6, 7
            System.arraycopy(fixedArea, 0, pages[5], 0, 4);
            System.arraycopy(fixedArea, 4, pages[6], 0, 4);
            System.arraycopy(fixedArea, 8, pages[7], 0, 4);

            // Page 4: Operator ID (byte 0) + flags (byte 2-3)
            int operatorId = Integer.parseInt(operatorInput.getText().toString().trim());
            if (operatorId < 0 || operatorId > 255) {
                Toast.makeText(this, "Operator ID must be 0-255", Toast.LENGTH_SHORT).show();
                return false;
            }
            pages[4][0] = (byte) operatorId;

            return true;

        } catch (NumberFormatException e) {
            Toast.makeText(this, "Invalid number format", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private void encodeBits(byte[] data, int firstBit, int length, int value) {
        for (int i = 0; i < length; i++) {
            int bitPos = firstBit + i;
            int byteIdx = bitPos / 8;
            int bitIdx = bitPos % 8;
            if ((value >> i & 1) != 0) {
                data[byteIdx] |= (byte) (1 << bitIdx);
            } else {
                data[byteIdx] &= (byte) ~(1 << bitIdx);
            }
        }
    }

    private static int bytesToInt(byte[] data, int firstBit, int length) {
        int result = 0;
        int currentByte = firstBit / 8;
        int firstBitInByte = firstBit % 8;
        int lastByte = (firstBit + length - 1) / 8;
        int lastBit = (firstBit + length - 1) % 8;
        while (currentByte < lastByte) {
            int offset = 8 * (lastByte - currentByte - 1) + lastBit + 1;
            int mask = 0xFF >> firstBitInByte;
            result += (data[currentByte] & mask) << offset;
            firstBitInByte = 0;
            currentByte++;
        }
        int mask = 0xFF >> firstBitInByte;
        if (lastBit < 7) {
            mask &= (0xFF00 >> (lastBit + 1)) & 0xFF;
        }
        result += (data[currentByte] & mask) >> (7 - lastBit);
        return result;
    }

    private static byte[] hexStringToBytes(String s) {
        int len = s.length();
        byte[] data = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            data[i / 2] = (byte) ((Character.digit(s.charAt(i), 16) << 4)
                    + Character.digit(s.charAt(i+1), 16));
        }
        return data;
    }

    @Override
    public void onTagDiscovered(Tag tag) {
        if (!waitingForTag || reviewPending) return;

        // Try UMC backdoor detection and configuration (unchanged).
        configureUmc(tag);

        MifareUltralight mifare = MifareUltralight.get(tag);
        if (mifare == null) {
            runOnUiThread(() -> Toast.makeText(this, "Not a MIFARE Ultralight tag", Toast.LENGTH_SHORT).show());
            cancelWrite();
            return;
        }

        // G15.14: read/decode the card before touching it, then show a
        // dry-run warning.  A failed read is reported but does not block a
        // deliberate write.
        byte[][] existing = null;
        String readError = null;
        try {
            mifare.connect();
            existing = readExistingPages(mifare);
        } catch (Exception e) {
            readError = e.getMessage() != null ? e.getMessage() : "I/O error";
        } finally {
            try { mifare.close(); } catch (Exception ignored) {}
        }

        MifareWritePlan.Result plan = MifareWritePlan.analyze(existing, pages);
        if (readError != null) {
            plan.warnings.add(0, "existing card could not be read: " + readError);
        }
        final byte[][] existingPages = existing;
        final MifareWritePlan.Result finalPlan = plan;
        reviewPending = true;
        runOnUiThread(() -> reviewWrite(tag, existingPages, finalPlan));
    }

    private void configureUmc(Tag tag) {
        NfcA nfcA = NfcA.get(tag);
        if (nfcA == null) return;
        try {
            nfcA.connect();
            String pwd = umcPasswordInput.getText().toString().trim();
            if (pwd.length() != 8) pwd = "00000000";
            String pwdPREFIX = "CF" + pwd;

            byte[] resp = nfcA.transceive(hexStringToBytes(pwdPREFIX + "C6"));
            if (resp != null && resp.length >= 2 && (resp[0] & 0xFF) == 0x90) {
                nfcA.transceive(hexStringToBytes(pwdPREFIX + "6A01"));
                nfcA.transceive(hexStringToBytes(pwdPREFIX + "6BFB"));
                nfcA.transceive(hexStringToBytes("A20300000000"));
                if (restoreModeCheck.isChecked()) {
                    nfcA.transceive(hexStringToBytes(pwdPREFIX + "3204"));
                }
                runOnUiThread(() -> Toast.makeText(this, "UMC reset OK", Toast.LENGTH_SHORT).show());
            }
            nfcA.close();
        } catch (Exception ignored) {
            // Not a UMC, proceed normally.
        }
    }

    /** Read pages 0-15; throws when the identity/ticket pages are unreadable. */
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

    private void reviewWrite(Tag tag, byte[][] existing, MifareWritePlan.Result plan) {
        if (!plan.hasWarnings()) {
            startWrite(tag, existing);
            return;
        }
        reviewPending = true;
        new AlertDialog.Builder(this)
                .setTitle("Review write (decode-before-write)")
                .setMessage(plan.summary())
                .setPositiveButton("Write anyway", (d, w) -> startWrite(tag, existing))
                .setNegativeButton("Cancel", (d, w) -> cancelWrite())
                .setOnCancelListener(d -> cancelWrite())
                .show();
    }

    private void startWrite(Tag tag, byte[][] existing) {
        reviewPending = false;
        new Thread(() -> performWrite(tag, existing)).start();
    }

    private void performWrite(Tag tag, byte[][] existing) {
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

            int written = 0;
            int skipped = 0;
            for (int i = 3; i < 16; i++) {
                if (i < locked.length && locked[i]) {
                    skipped++;
                    continue;
                }
                // Skip pages that are already byte-identical; this keeps the
                // write minimal and never touches an unchanged page.
                if (existing != null && i < existing.length
                        && Arrays.equals(existing[i], pages[i])) {
                    continue;
                }
                mifare.writePage(i, pages[i]);
                written++;
            }
            mifare.close();

            String msg = "Written " + written + " pages";
            if (skipped > 0) msg += ", " + skipped + " locked skipped";
            finishWrite(msg);
        } catch (Exception e) {
            String err = e.getMessage();
            finishWrite("Write failed: " + (err != null ? err : "unknown error"));
        }
    }

    private void finishWrite(String message) {
        waitingForTag = false;
        reviewPending = false;
        try {
            NfcAdapter adapter = NfcAdapter.getDefaultAdapter(this);
            if (adapter != null) adapter.disableReaderMode(this);
        } catch (Exception ignored) {}
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
    }

    private void cancelWrite() {
        waitingForTag = false;
        reviewPending = false;
        try {
            NfcAdapter adapter = NfcAdapter.getDefaultAdapter(this);
            if (adapter != null) adapter.disableReaderMode(this);
        } catch (Exception ignored) {}
    }
}