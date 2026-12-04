/*
 * Copyright (C) 2013 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ang3l.opus.decoder;

import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.TagLostException;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.NfcA;
import android.nfc.tech.NfcB;
import android.util.Log;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import ang3l.opus.decoder.AtlasEnumeration.FileReport;

/**
 * Callback class, invoked when an NFC card is scanned while the device is running in reader mode.
 *
 * Reader mode can be invoked by calling NfcAdapter
 */
public class CardReader implements NfcAdapter.ReaderCallback {
    private static final String TAG = "CardReader";

    // ISO-DEP command HEADER for selecting an AID.
    // Format: [Class | Instruction | Parameter 1 | Parameter 2]
    private static final String SELECT_APDU_HEADER = "94a40800042000";
    private static final String READRECORD_APDU_HEADER = "94b20";
    // "OK" status word sent in response to SELECT AID command (0x9000)
    private static final byte[] SELECT_OK_SW = {(byte) 0x90, (byte) 0x00};

    // XSCP log APDU flow for Montreal OPUS cards (1TIC.ICA applet)
    // From STM home reload tool (tlb.opusenligne.ca, 2020)
    private static final byte[] SELECT_1TIC_ICA = {
        (byte)0x00, (byte)0xA4, (byte)0x04, (byte)0x00,
        (byte)0x08, 0x31, 0x54, 0x49, 0x43, 0x2E, 0x49, 0x43, 0x41
    };
    private static final byte[] GET_RESPONSE = {(byte)0x00, (byte)0xC0, (byte)0x00, (byte)0x00, (byte)0x00};
    // Calypso stored-value read (safe read-only probe).  P1=0 -> v1 frame,
    // P2=0x09 -> debit key object 0x30 / OID 0x86, Le=0x1E (v1 debit limit).
    private static final byte[] SVGET_V1_DEBIT = {
            (byte)0x00, (byte)0x7C, (byte)0x00, (byte)0x09, (byte)0x1E
    };
    // Fallback when the card only accepts the v2 frame (P1=1, Le >= 0x3E).
    private static final byte[] SVGET_V2_DEBIT = {
            (byte)0x00, (byte)0x7C, (byte)0x01, (byte)0x09, (byte)0x3E
    };
    // Montreal file IDs from log: 0x3C1D, 0x441D, 0x4C1D, 0x541D, 0x5C1D, 0x641D, 0x6C1D, 0x741D, 0x7C1D, 0x841D, 0x8C1D
    private static final int[] MTL_CONTRACT_FILES = {0x3C, 0x44, 0x4C, 0x54, 0x5C, 0x64, 0x6C, 0x74, 0x7C, 0x84, 0x8C};

    // Physical OPUS read rule (cdm.readrule): SELECT AID, SELECT MF, then
    // 29-byte records from these SFIs.  Roles 07/08/09/19/1E are recovered
    // from the HID decoder (xp.e); 1D/11 are read by the same rule but their
    // semantic role is not published.
    private static final byte[] SELECT_OPUS_AID = Utils.HexStringToByteArray(
            "00A404000BA000000291D12404009101");
    private static final byte[] SELECT_MF = Utils.HexStringToByteArray("00A40000023F00");
    private static final int[][] READ_RULE_FILES = {
            {0x07, 1}, {0x08, 3}, {0x1E, 1}, {0x09, 4},
            {0x19, 1}, {0x1D, 3}, {0x11, 4}
    };
    // Ticket EFs: the four legacy slots plus two additional probes.
    private static final int[] TICKET_FIDS = {
            0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x202F
    };
    // Contract records beyond the four slots consumed by Opus.
    private static final int EXTRA_CONTRACT_RECORDS = 8;

    // ---- G20 deep enumeration safety limits ----
    private static final int ENUM_PROBE_TIMEOUT_MS = 1500;
    private static final int ENUM_MAX_RECORDS = AtlasEnumeration.MAX_RECORDS;
    private static final int ENUM_MAX_PROBES = 900;
    private static final int ENUM_REPORT_CHARS = 24000;

    // Weak reference to prevent retain loop. mAccountCallback is responsible for exiting
    // foreground mode before it becomes invalid (e.g. during onPause() or onStop()).
    private WeakReference<AccountCallback> mAccountCallback;
    private boolean mFullEnumeration = false;

    public interface AccountCallback {
        void onAccountReceived(Card myCard);

        /**
         * Called on the reader thread when a discovered tag is not a supported
         * MIFARE Ultralight/NTAG card (or cannot be read).  The default
         * implementation only logs so existing callbacks keep working.
         */
        default void onTagUnsupported(String reason) {
            Log.w(TAG, "Unsupported tag: " + reason);
        }

        /**
         * Optional progress hook for the opt-in deep enumeration.  It is
         * called on the reader thread; implementations should marshal to the
         * UI thread.  The default only logs so existing callbacks work.
         */
        default void onEnumerationProgress(String message) {
            Log.i(TAG, "Enumeration: " + message);
        }
    }

    public CardReader(AccountCallback accountCallback) {
        mAccountCallback = new WeakReference<AccountCallback>(accountCallback);
    }

    public void setFullEnumeration(boolean enable) {
        mFullEnumeration = enable;
    }

    public static int byteArrayToInt(byte[] b)
    {
        int value = 0;
        for (int i = 0; i < 4; i++) {
            int shift = (4 - 1 - i) * 8;
            value += (b[i] & 0x000000FF) << shift;
        }
        return value;
    }
    /**
     * Callback when a new tag is discovered by the system.
     *
     * <p>Communication with the card should take place here.
     *
     * @param tag Discovered tag
     */
    @Override
    public void onTagDiscovered(Tag tag) {
        Log.v(TAG, "New tag discovered");
        // Android's Host-based Card Emulation (HCE) feature implements the ISO-DEP (ISO 14443-4)
        // protocol.
        //
        // In order to communicate with a device using HCE, the discovered tag should be processed
        // using the IsoDep class.
        String sIsoDep = IsoDep.class.getName();
        String sNfcB = NfcB.class.getName();
        if (MifareUltralight.get(tag) != null) {
            readMifareCard(tag);
        } else if (tag.toString().contains(sNfcB) || tag.toString().contains(sIsoDep)) {
            IsoDep OpusCard = IsoDep.get(tag);
            if (OpusCard != null) {
                Log.i(TAG, "Opus detected");

                byte[][] dataTransit = new byte[3][];
                byte[][] dataSubscription = new byte[4][];
                byte[][] dataTicket = new byte[4][];

                // Raw trace / FCI for the ATLAS diagnostics view.  Everything
                // here is read-only; the trace is capped by appendApdu().
                StringBuilder apduTrace = new StringBuilder();
                byte[] fci2001 = null, fci2010 = null, fci2020 = null;
                byte[] fci202A = null, fci202B = null, fci202C = null, fci202D = null;
                byte[] atrHist = null, atsHi = null;

                try {
                    OpusCard.connect();
                    try {
                        atrHist = OpusCard.getHistoricalBytes();
                        atsHi = OpusCard.getHiLayerResponse();
                    } catch (Exception ignored) {
                        // Some stacks throw when no ATS is available.
                    }

                    // Try Montreal-style SELECT first (1TIC.ICA applet),
                    // fall back to direct file selection if it fails
                    byte[] selectResponse;
                    try {
                        selectResponse = transceiveLogged(OpusCard, SELECT_1TIC_ICA,
                                "SELECT 1TIC.ICA", apduTrace);
                        if (selectResponse.length == 2 && selectResponse[0] == (byte)0x90 && selectResponse[1] == 0x00) {
                            Log.i(TAG, "Montreal OPUS detected (1TIC.ICA)");
                            // Get response data from SELECT
                            transceiveLogged(OpusCard, GET_RESPONSE, "GET RESPONSE", apduTrace);
                            // Use Montreal file IDs for contract reads
                        } else {
                            Log.i(TAG, "1TIC.ICA not found, trying direct file selection");
                            selectResponse = transceiveLogged(OpusCard,
                                    Utils.HexStringToByteArray("94A4000002000219"),
                                    "SELECT 0219", apduTrace);
                        }
                    } catch (Exception e) {
                        Log.i(TAG, "1TIC.ICA SELECT failed, trying direct file selection");
                        selectResponse = transceiveLogged(OpusCard,
                                Utils.HexStringToByteArray("94A4000002000219"),
                                "SELECT 0219 (fallback)", apduTrace);
                    }

                    // If direct file selection failed too, try original flow
                    if (selectResponse.length == 2 && selectResponse[1] == (byte)0x6E) {
                        Log.i(TAG, "Direct SELECT failed, using original flow");
                        transceiveLogged(OpusCard,
                                Utils.HexStringToByteArray("94A4000002000219"),
                                "SELECT 0219 (retry)", apduTrace);
                    }

                    // ICC (Card ID)
                    byte[] dataID = transceiveLogged(OpusCard,
                            Utils.HexStringToByteArray("94B201041D"),
                            "READ RECORD ICC (SFI 04?)", apduTrace);

                    // Enviroment (Expiration)
                    fci2001 = transceiveLogged(OpusCard, getSelectApdu("2001"),
                            "SELECT 2001", apduTrace);
                    byte[] dataExp = transceiveLogged(OpusCard, getReadApdu(1),
                            "READ 2001 rec 1", apduTrace);

                    // Transit
                    fci2010 = transceiveLogged(OpusCard, getSelectApdu("2010"),
                            "SELECT 2010", apduTrace);
                    for(int i = 0; i < 3; i++){
                        dataTransit[i] = transceiveLogged(OpusCard, getReadApdu(i+1),
                                "READ 2010 rec " + (i + 1), apduTrace);
                    }
                    //Fake Transit, uncomment next block
//                    dataTransit[0] = Utils.HexStringToByteArray("70AA3500000CF000282040014877B85515C622");
//                    dataTransit[1] = Utils.HexStringToByteArray("70AA2B80000CF0002835F0016077B85515C620");
//                    dataTransit[2] = Utils.HexStringToByteArray("70923380000CF00028B338013877B849150622");

                    // Subscription
                    fci2020 = transceiveLogged(OpusCard, getSelectApdu("2020"),
                            "SELECT 2020", apduTrace);
                    for(int i = 0; i < 4; i++){
                        dataSubscription[i] = transceiveLogged(OpusCard, getReadApdu(i+1),
                                "READ 2020 rec " + (i + 1), apduTrace);
                    }
                    //Fake Subs, uncomment next block
//                    dataSubscription[0] = Utils.HexStringToByteArray("1E0A092B80000007F48DB66826E0");
//                    dataSubscription[1] = Utils.HexStringToByteArray("1E0A0043B5F8D8D7F48DAF966A00");
//                    dataSubscription[2] = Utils.HexStringToByteArray("1E0A0043B2A4CB87F48D94E6D600");
//                    dataSubscription[3] = Utils.HexStringToByteArray("1E0A079BB2E6CBD7F48D9736E800");

                    // Ticket
                    fci202A = transceiveLogged(OpusCard, getSelectApdu("202A"),
                            "SELECT 202A", apduTrace);
                    dataTicket[0] = transceiveLogged(OpusCard, getReadApdu(1),
                            "READ 202A rec 1", apduTrace);
                    fci202B = transceiveLogged(OpusCard, getSelectApdu("202B"),
                            "SELECT 202B", apduTrace);
                    dataTicket[1] = transceiveLogged(OpusCard, getReadApdu(1),
                            "READ 202B rec 1", apduTrace);
                    fci202C = transceiveLogged(OpusCard, getSelectApdu("202C"),
                            "SELECT 202C", apduTrace);
                    dataTicket[2] = transceiveLogged(OpusCard, getReadApdu(1),
                            "READ 202C rec 1", apduTrace);
                    fci202D = transceiveLogged(OpusCard, getSelectApdu("202D"),
                            "SELECT 202D", apduTrace);
                    dataTicket[3] = transceiveLogged(OpusCard, getReadApdu(1),
                            "READ 202D rec 1", apduTrace);

                    Opus mainCard = new Opus(dataID, dataExp, dataTransit, dataSubscription, dataTicket);
                    Card card = mainCard.getCard();
                    card.addExtraData("_enumerate", new byte[]{(byte)0xFF}); // marker that enumeration ran

                    addDiagnosticExtras(card, tag, atrHist, atsHi);
                    addExtra(card, "_icc", dataID);
                    if (isOk(dataExp)) {
                        card.addExtraData("_environment", stripSw(dataExp));
                    }
                    addExtra(card, "_fci_select", selectResponse);
                    byte[] selectAid = AtlasCatalog.extractAid(stripSw(selectResponse));
                    if (selectAid != null && selectAid.length > 0) {
                        card.addExtraData("_aid", selectAid);
                    }
                    addExtra(card, "_fci_2001", fci2001);
                    addExtra(card, "_fci_2010", fci2010);
                    addExtra(card, "_fci_2020", fci2020);
                    addExtra(card, "_fci_202A", fci202A);
                    addExtra(card, "_fci_202B", fci202B);
                    addExtra(card, "_fci_202C", fci202C);
                    addExtra(card, "_fci_202D", fci202D);

                    probeStoredValue(OpusCard, card, apduTrace);

                    // ---- Quick extra probes (always runs, safe) ----
                    // Contract files: 0x3C1D, 0x441D... 0x8C1D (step 0x0800)
                    for (int fi = 0; fi < MTL_CONTRACT_FILES.length; fi++) {
                        try {
                            String fileId = String.format("%02X1D", MTL_CONTRACT_FILES[fi]);
                            transceiveLogged(OpusCard, getSelectApdu(fileId),
                                    "SELECT " + fileId, apduTrace);
                            byte[] record = transceiveLogged(OpusCard, getReadApdu(1),
                                    "READ " + fileId + " rec 1", apduTrace);
                            if (record != null && record.length >= 2) {
                                String key = "contract_" + String.format("%04X", MTL_CONTRACT_FILES[fi] * 256 + 0x1D);
                                card.addExtraData(key, record);
                            }
                        } catch (Exception ignored) {}
                    }
                    // ---- Extended contract/ticket slots (G10) ----
                    readExtraOpusFiles(OpusCard, card, apduTrace);
                    // ---- Physical OPUS read rule (SFI 07/08/1E/09/19/1D/11) ----
                    readOpusReadRule(OpusCard, card, apduTrace);

                    // ---- FCI-first deep enumeration (opt-in, safe reads) ----
                    if (mFullEnumeration) {
                        runDeepEnumeration(OpusCard, card, apduTrace);
                    }
                    card.addExtraData("_apdu_log", apduTrace.toString().getBytes(StandardCharsets.UTF_8));

                    mAccountCallback.get().onAccountReceived(card);


                }
                catch (IOException e) {
                    Log.e(TAG, "Error communicating with card: " + e.toString());
                }

            }
        } else if (NfcA.get(tag) != null) {
            notifyUnsupported("This NFC-A tag is not a MIFARE Ultralight/NTAG card");
        } else {
            notifyUnsupported("Unsupported NFC tag: " + tag);
        }
    }

    /**
     * Read a MIFARE Ultralight family tag.
     *
     * <p>The first-generation Ultralight is only 16 pages, but Ultralight EV1,
     * Ultralight C and the NTAG21x family expose more.  GET_VERSION (0x60)
     * identifies the exact part and its storage size; if the command is not
     * supported we fall back to {@link MifareUltralight#getType()} and the
     * classic 16-page layout.
     */
    private void readMifareCard(Tag tag) {
        MifareUltralight mifareCard = MifareUltralight.get(tag);
        if (mifareCard == null) {
            notifyUnsupported("This tag is not a MIFARE Ultralight/NTAG card");
            return;
        }

        int ultraLightType = MifareUltralight.TYPE_UNKNOWN;
        byte[] version = null;
        try {
            ultraLightType = mifareCard.getType();
            version = readGetVersion(tag);

            int pageCount = pageCountFor(version, ultraLightType);
            Log.i(TAG, "Occa detected: " + describeTag(version, ultraLightType)
                    + "; reading up to " + pageCount + " pages");

            mifareCard.connect();
            byte[][] cardData = readFullPages(mifareCard, pageCount);

            // G15.10: only decode page 3 as the OTP ticket bitmap when the
            // tag family is not NTAG.  GET_VERSION byte 2 = 0x04 means the
            // page is a Capability Container.  No version (classic path)
            // keeps the old decode.
            boolean page3TicketBitmap = AtlasFiles.mifarePage3IsTicketBitmap(version);
            Mifare mainCard = new Mifare(cardData, page3TicketBitmap);
            Card card = mainCard.getCard();
            card.addExtraData("_pages", Integer.toString(cardData.length).getBytes());
            if (version != null) card.addExtraData("_version", version);
            card.addExtraData("_page3_ticket_bitmap",
                    Boolean.toString(page3TicketBitmap).getBytes(StandardCharsets.UTF_8));
            card.addExtraData("_tag_description",
                    describeTag(version, ultraLightType).getBytes(StandardCharsets.UTF_8));
            String tech = AtlasCatalog.describeTechnology("MifareUltralight",
                    null, describeTag(version, ultraLightType));
            card.addExtraData("_card_tech", tech.getBytes(StandardCharsets.UTF_8));
            if (tag.getId() != null) card.addExtraData("_uid", tag.getId());

            AccountCallback callback = mAccountCallback.get();
            if (callback != null) callback.onAccountReceived(card);

        } catch (IOException e) {
            Log.e(TAG, "Error communicating with card: " + e.toString());
            notifyUnsupported("Could not read MIFARE card: "
                    + (e.getMessage() != null ? e.getMessage() : "I/O error"));
        } finally {
            try {
                mifareCard.close();
            } catch (Exception ignored) {
                // Tag may already be gone.
            }
        }
    }

    /** Issue GET_VERSION (0x60) through NfcA; returns null if unsupported. */
    private static byte[] readGetVersion(Tag tag) {
        NfcA nfcA = NfcA.get(tag);
        if (nfcA == null) return null;
        try {
            nfcA.connect();
            byte[] response = nfcA.transceive(new byte[]{0x60});
            if (response != null && response.length >= 8) {
                Log.i(TAG, "GET_VERSION: " + Utils.bytesToHex(response));
                return response;
            }
            Log.i(TAG, "GET_VERSION unsupported (short/empty response)");
        } catch (Exception e) {
            Log.i(TAG, "GET_VERSION unsupported: " + e.getMessage());
        } finally {
            try {
                nfcA.close();
            } catch (Exception ignored) {
                // Nothing to do.
            }
        }
        return null;
    }

    /**
     * Number of 4-byte pages to read.  GET_VERSION byte 6 is the NXP storage
     * size code; the mapping is from AN10833 / the part datasheets.
     */
    private static int pageCountFor(byte[] version, int ultraLightType) {
        if (version != null && version.length >= 8) {
            switch (version[6] & 0xFF) {
                case 0x0B: return 20;   // MF0UL11 / NTAG210
                case 0x0E: return 41;   // MF0UL21 / NTAG212
                case 0x0F: return 45;   // NTAG213
                case 0x11: return 135;  // NTAG215
                case 0x13: return 231;  // NTAG216
                default: break;
            }
        }
        if (ultraLightType == MifareUltralight.TYPE_ULTRALIGHT_C) {
            // 48 pages total, but the 4 key pages are not readable.
            return 44;
        }
        return 16; // classic MIFARE Ultralight / NTAG203
    }

    private static String describeTag(byte[] version, int ultraLightType) {
        if (version != null && version.length >= 8) {
            int productType = version[2] & 0xFF;
            int family = productType & 0x0F;
            int storage = version[6] & 0xFF;
            if (family == 0x03) {
                if (storage == 0x0B) return "MIFARE Ultralight EV1 MF0UL11";
                if (storage == 0x0E) return "MIFARE Ultralight EV1 MF0UL21";
                return String.format("MIFARE Ultralight EV1 (storage 0x%02X)", storage);
            }
            if (family == 0x04) {
                switch (storage) {
                    case 0x0B: return "NTAG210";
                    case 0x0E: return "NTAG212";
                    case 0x0F: return "NTAG213";
                    case 0x11: return "NTAG215";
                    case 0x13: return "NTAG216";
                    default: break;
                }
                return String.format("NTAG (storage 0x%02X)", storage);
            }
            return String.format("NXP product type 0x%02X (storage 0x%02X)",
                    productType, storage);
        }
        if (ultraLightType == MifareUltralight.TYPE_ULTRALIGHT_C) {
            return "MIFARE Ultralight C";
        }
        return "MIFARE Ultralight";
    }

    /**
     * Read pages 0..pageCount-1 in 4-page READ chunks.  The first failed read
     * terminates the scan (classic Ultralight stops at page 16; EV1/NTAG may
     * have locked or inaccessible tail pages).  At least 16 pages are always
     * returned so the classic decoder keeps a complete layout.
     */
    private static byte[][] readFullPages(MifareUltralight mifare, int pageCount)
            throws IOException {
        int target = Math.max(16, pageCount);
        byte[][] pages = new byte[target][4];
        int lastRead = 0;

        for (int page = 0; page < target; page += 4) {
            byte[] chunk;
            try {
                chunk = mifare.readPages(page);
            } catch (IOException e) {
                Log.w(TAG, "readPages(" + page + ") stopped: " + e.getMessage());
                break;
            }
            if (chunk == null || chunk.length < 16) {
                Log.w(TAG, "readPages(" + page + ") returned a short chunk");
                break;
            }
            for (int i = 0; i < 4; i++) {
                int index = page + i;
                if (index >= target) break;
                pages[index] = Arrays.copyOfRange(chunk, i * 4, i * 4 + 4);
            }
            lastRead = Math.min(target, page + 4);
        }

        if (lastRead < 16) {
            throw new IOException("only " + lastRead + " of 16 pages readable");
        }
        return Arrays.copyOf(pages, lastRead);
    }

    private void notifyUnsupported(String reason) {
        Log.w(TAG, "Unsupported tag: " + reason);
        AccountCallback callback = mAccountCallback.get();
        if (callback != null) callback.onTagUnsupported(reason);
    }

    // ------------------------------------------------------------------
    // ATLAS diagnostics capture
    // ------------------------------------------------------------------

    private static byte[] transceiveLogged(IsoDep iso, byte[] command, String label,
                                           StringBuilder log) throws IOException {
        byte[] response = iso.transceive(command);
        appendApdu(log, label, command, response);
        return response;
    }

    private static void appendApdu(StringBuilder log, String label,
                                   byte[] command, byte[] response) {
        if (log.length() > 24000) {
            if (!log.toString().contains("[trace truncated]")) {
                log.append("[trace truncated]\n");
            }
            return;
        }
        log.append(label).append('\n');
        log.append("  TX ").append(AtlasCatalog.hex(command, 96)).append('\n');
        log.append("  DEC ").append(AtlasCatalog.describeApdu(command)).append('\n');
        if (response == null) {
            log.append("  RX <null>\n");
        } else {
            log.append("  RX ").append(AtlasCatalog.hex(response, 128)).append('\n');
            log.append("  SW ").append(AtlasCatalog.describeSw(response)).append('\n');
        }
    }

    private static void addDiagnosticExtras(Card card, Tag tag, byte[] atrHist,
                                            byte[] atsHi) {
        if (tag.getId() != null) {
            card.addExtraData("_uid", tag.getId());
        }
        if (atrHist != null && atrHist.length > 0) {
            card.addExtraData("_atr_hist", atrHist);
        }
        if (atsHi != null && atsHi.length > 0) {
            card.addExtraData("_ats_hi", atsHi);
        }
        String[] techs = tag.getTechList();
        String techList = "";
        if (techs != null) {
            StringBuilder sb = new StringBuilder();
            for (String t : techs) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(t);
            }
            techList = sb.toString();
            card.addExtraData("_tech", techList.getBytes(StandardCharsets.UTF_8));
        }
        card.addExtraData("_card_tech",
                AtlasCatalog.describeTechnology(techList, atrHist, null)
                        .getBytes(StandardCharsets.UTF_8));
        try {
            NfcA nfcA = NfcA.get(tag);
            if (nfcA != null) {
                card.addExtraData("_atqa", nfcA.getAtqa());
                card.addExtraData("_sak", new byte[]{(byte) nfcA.getSak()});
            }
        } catch (Exception ignored) {
        }
        try {
            NfcB nfcB = NfcB.get(tag);
            if (nfcB != null) {
                card.addExtraData("_nfcb_appdata", nfcB.getApplicationData());
                card.addExtraData("_nfcb_protocol", nfcB.getProtocolInfo());
            }
        } catch (Exception ignored) {
        }
        card.addExtraData("_read_rule", AtlasCatalog.readRuleSummary()
                .getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Read-only SVGet probe (INS 0x7C, P2=0x09 -> debit key).  It runs after
     * all ticket/contract reads so it cannot disturb them.  Failures are
     * recorded verbatim instead of aborting the card read.
     */
    private static void probeStoredValue(IsoDep iso, Card card, StringBuilder trace) {
        byte[] response;
        boolean v2 = false;
        try {
            response = transceiveLogged(iso, SVGET_V1_DEBIT, "SVGET v1 debit", trace);
            int sw = swOf(response);
            if (sw == 0x6A86 || sw == 0x6700) {
                // P1=1 / Le=0x3E is the v2 frame this card may require.
                byte[] fallback = transceiveLogged(iso, SVGET_V2_DEBIT,
                        "SVGET v2 debit (fallback)", trace);
                response = fallback;
                v2 = true;
            }
        } catch (Exception e) {
            card.addExtraData("_sv_probe_error",
                    e.toString().getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (response == null) {
            card.addExtraData("_sv_probe_error",
                    "null response".getBytes(StandardCharsets.UTF_8));
            return;
        }
        card.addExtraData("_sv_get_mode",
                (v2 ? "v2" : "v1").getBytes(StandardCharsets.UTF_8));
        int sw = swOf(response);
        card.addExtraData("_sv_get_sw",
                String.format("%04X", sw).getBytes(StandardCharsets.UTF_8));
        if (sw == 0x9000 && response.length >= 3) {
            byte[] data = new byte[response.length - 2];
            System.arraycopy(response, 0, data, 0, data.length);
            card.addExtraData("_sv_get", data);
        } else {
            card.addExtraData("_sv_get_raw", response);
        }
    }

    private static int swOf(byte[] response) {
        if (response == null || response.length < 2) return -1;
        return ((response[response.length - 2] & 0xFF) << 8)
                | (response[response.length - 1] & 0xFF);
    }

    private static void addExtra(Card card, String key, byte[] value) {
        if (value != null && value.length > 0) {
            card.addExtraData(key, value);
        }
    }

    private static byte[] stripSw(byte[] response) {
        if (response == null) return null;
        if (response.length >= 2
                && (response[response.length - 2] & 0xFF) == 0x90
                && (response[response.length - 1] & 0xFF) == 0x00) {
            byte[] data = new byte[response.length - 2];
            System.arraycopy(response, 0, data, 0, data.length);
            return data;
        }
        return response;
    }

    private static boolean isOk(byte[] response) {
        return response != null && response.length >= 2
                && (response[response.length - 2] & 0xFF) == 0x90
                && (response[response.length - 1] & 0xFF) == 0x00;
    }

    /**
     * Read the contract/ticket slots that do not fit the four-slot Opus
     * model.  The raw records are stored with their FID (and record number)
     * so the ATLAS view can show them even when no product is known.
     */
    private void readExtraOpusFiles(IsoDep iso, Card card, StringBuilder trace) {
        // Contract records 5..8 in the subscription EF 0x2020.
        for (int rec = 5; rec <= EXTRA_CONTRACT_RECORDS; rec++) {
            try {
                transceiveLogged(iso, getSelectApdu("2020"),
                        "SELECT 2020 (extra)", trace);
                byte[] resp = transceiveLogged(iso, getReadApdu(rec),
                        "READ 2020 rec " + rec, trace);
                if (isOk(resp) && resp.length > 2) {
                    card.addExtraData("contract_2020_rec" + rec, stripSw(resp));
                }
            } catch (Exception ignored) {
                // Stop probing after the first card that does not answer.
                break;
            }
        }
        // Ticket slots beyond the four legacy ones (0x202E/0x202F).
        for (int i = 4; i < TICKET_FIDS.length; i++) {
            int fid = TICKET_FIDS[i];
            try {
                String id = String.format(Locale.US, "%04X", fid);
                byte[] select = transceiveLogged(iso, getSelectApdu(id),
                        "SELECT " + id + " (extra)", trace);
                if (!isOk(select)) continue;
                byte[] resp = transceiveLogged(iso, getReadApdu(1),
                        "READ " + id + " rec 1 (extra)", trace);
                if (isOk(resp) && resp.length > 2) {
                    card.addExtraData("contract_" + id, stripSw(resp));
                }
            } catch (Exception ignored) {
                // Keep the other slots; a missing slot is normal.
            }
        }
    }

    /**
     * Execute the physical OPUS read rule from {@code cdm.readrule}: SELECT
     * the OPUS AID, SELECT MF, then read every record of SFI
     * 07/08/1E/09/19/1D/11.  Every record is kept raw under
     * {@code sfi_XX_recN}; the recovered roles get a friendly alias too.
     */
    private void readOpusReadRule(IsoDep iso, Card card, StringBuilder trace) {
        byte[] fci = null;
        try {
            fci = transceiveLogged(iso, SELECT_OPUS_AID,
                    "SELECT AID A000000291D12404009101", trace);
            addExtra(card, "_fci_opus", fci);
            byte[] aid = AtlasCatalog.extractAid(stripSw(fci));
            if (aid != null && aid.length > 0
                    && !card.getExtraData().containsKey("_aid")) {
                card.addExtraData("_aid", aid);
            }
        } catch (Exception e) {
            card.addExtraData("_read_rule_note",
                    ("SELECT AID failed: " + e).getBytes(StandardCharsets.UTF_8));
        }
        try {
            transceiveLogged(iso, SELECT_MF, "SELECT MF (read rule)", trace);
        } catch (Exception ignored) {
            // Some cards refuse MF selection; the SFI reads may still work.
        }

        StringBuilder summary = new StringBuilder();
        for (int[] file : READ_RULE_FILES) {
            int sfi = file[0];
            int expected = file[1];
            int read = 0;
            for (int rec = 1; rec <= expected; rec++) {
                byte[] resp;
                String label = String.format(Locale.US,
                        "READ RECORD SFI %02X rec %d", sfi, rec);
                try {
                    resp = transceiveLogged(iso, readRecordSfi(rec, sfi), label, trace);
                    if (!isOk(resp)) {
                        // Retry with the Calypso proprietary CLA used by the
                        // existing Montreal flow.
                        resp = transceiveLogged(iso, readRecordSfiCalypso(rec, sfi),
                                label + " (CLA 94)", trace);
                    }
                } catch (Exception e) {
                    break;
                }
                if (!isOk(resp) || resp.length <= 2) break;
                byte[] data = stripSw(resp);
                read++;
                card.addExtraData(String.format(Locale.US, "sfi_%02X_rec%d", sfi, rec), data);
                storeReadRuleAlias(card, sfi, rec, data);
            }
            if (summary.length() > 0) summary.append(", ");
            summary.append(String.format(Locale.US, "SFI %02X %d/%d", sfi, read, expected));
        }
        card.addExtraData("_read_rule_read",
                summary.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void storeReadRuleAlias(Card card, int sfi, int rec, byte[] data) {
        switch (sfi) {
            case 0x07:
                card.addExtraData("_readrule_environment", data);
                break;
            case 0x08:
                card.addExtraData("_readrule_contract_" + rec, data);
                break;
            case 0x09:
                card.addExtraData("_readrule_event_" + rec, data);
                break;
            case 0x19:
                card.addExtraData("_readrule_counters", data);
                break;
            case 0x1E:
                card.addExtraData("_bcl", data);
                break;
            case 0x1D:
                card.addExtraData("_readrule_log_" + rec, data);
                break;
            case 0x11:
                card.addExtraData("_readrule_file11_" + rec, data);
                break;
            default:
                break;
        }
    }

    private static byte[] readRecordSfi(int rec, int sfi) {
        return new byte[]{0x00, (byte) 0xB2, (byte) rec,
                (byte) ((sfi << 3) & 0xFF), 0x00};
    }

    private static byte[] readRecordSfiCalypso(int rec, int sfi) {
        return new byte[]{(byte) 0x94, (byte) 0xB2, (byte) rec,
                (byte) ((sfi << 3) & 0xFF), 0x00};
    }

    byte[] getReadApdu(int i){ // i must be between 1 and 9
        String readString = READRECORD_APDU_HEADER + i + "0400";
        return Utils.HexStringToByteArray(readString);
    }

    byte[] getSelectApdu(String HexEnd){ // HexEnd must be 4 characters (Ex. 20A0)
        String selectString = SELECT_APDU_HEADER + HexEnd;
        return Utils.HexStringToByteArray(selectString);
    }

    // ------------------------------------------------------------------
    // G20 — FCI-first deep enumeration
    // ------------------------------------------------------------------

    /** Aborts the whole enumeration (tag loss, reconnect failure, budget). */
    private static final class EnumAbort extends IOException {
        EnumAbort(String message) {
            super(message);
        }
    }

    private void runDeepEnumeration(IsoDep iso, Card card, StringBuilder trace) {
        new EnumSession(iso, card, trace).run();
    }

    private void notifyEnumerationProgress(String message) {
        AccountCallback callback = mAccountCallback.get();
        if (callback != null) {
            try {
                callback.onEnumerationProgress(message);
            } catch (Exception ignored) {
                // A progress UI must never break the read.
            }
        }
    }

    /**
     * One enumeration run.  Kept as an inner class so the reconnect state
     * (current parent DF, probe budget, abort reason) is local to the tag.
     */
    private final class EnumSession {
        private final IsoDep iso;
        private final Card card;
        private final StringBuilder trace;
        private final List<AtlasEnumeration.FileReport> reports = new ArrayList<>();
        private final List<Integer> directoryFids = new ArrayList<>();
        private final Set<Integer> scannedFids = new LinkedHashSet<>();

        private int probes;
        private int currentParent = -1;
        private boolean selectionLost;
        private boolean aborted;
        private String abortReason;
        private int oldTimeout = -1;

        EnumSession(IsoDep iso, Card card, StringBuilder trace) {
            this.iso = iso;
            this.card = card;
            this.trace = trace;
        }

        void run() {
            try {
                oldTimeout = iso.getTimeout();
            } catch (Exception ignored) {
            }
            try {
                iso.setTimeout(ENUM_PROBE_TIMEOUT_MS);
                notifyEnumerationProgress("Deep enumeration: starting");
                card.addExtraData("_enumerate", new byte[]{(byte) 0xFF});
                card.addExtraData("_enum_mode",
                        "fci-first".getBytes(StandardCharsets.UTF_8));

                discoverDfs();
                readDirectoryEf();
                scanTargetedCandidates();
                readReadRuleReports();

                boolean recognized = isRecognized();
                if (!aborted && !recognized) {
                    notifyEnumerationProgress(
                            "Deep enumeration: unrecognised card, bounded fallback sweep");
                    card.addExtraData("_enum_discovery",
                            "bounded fallback sweep".getBytes(StandardCharsets.UTF_8));
                    scanFallbackSweep();
                } else if (!aborted) {
                    card.addExtraData("_enum_discovery",
                            "targeted FID map + directory + read rule"
                                    .getBytes(StandardCharsets.UTF_8));
                }
            } catch (EnumAbort e) {
                aborted = true;
                abortReason = e.getMessage();
                trace.append("[enumeration aborted] ").append(e.getMessage()).append('\n');
            } catch (Exception e) {
                aborted = true;
                abortReason = "internal error: " + e;
                Log.e(TAG, "Deep enumeration failed", e);
                trace.append("[enumeration failed] ").append(e).append('\n');
            } finally {
                restoreSelection();
                restoreTimeout();
                publish();
                notifyEnumerationProgress("Deep enumeration: "
                        + (aborted ? "aborted" : "done") + " ("
                        + reports.size() + " candidates, " + probes + " probes)");
            }
        }

        // ---- DF tree -------------------------------------------------

        private void discoverDfs() throws IOException {
            for (int fid : AtlasEnumeration.knownDfCandidates()) {
                if (!budget("DF 0x" + hex4(fid))) return;
                FileReport rep = new FileReport(fid, -1, "DF");
                rep.type = AtlasEnumeration.FileType.DF;
                byte[] response = selectFile(fid, "SELECT DF " + hex4(fid));
                int sw = AtlasEnumeration.statusWord(response);
                rep.fci = response;
                rep.statusWord = sw;
                rep.status = AtlasEnumeration.statusFromSw(sw);
                rep.role = dfRole(fid);
                if (isSelectOk(sw)) {
                    AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(response);
                    rep.setFcp(fcp);
                    rep.type = AtlasEnumeration.FileType.DF;
                    rep.status = AtlasEnumeration.Status.DF_SKIPPED;
                    currentParent = fid;
                    // Some profiles return the EF list (C0/C1) in the DF FCI.
                    List<Integer> dfFids = AtlasEnumeration.parseDirectoryFids(response);
                    if (!dfFids.isEmpty()) {
                        directoryFids.addAll(dfFids);
                        rep.decodeSummary = "DF FCI EF list: " + dfFids.size()
                                + " FID(s)";
                    }
                } else if (sw == 0x6283) {
                    rep.status = AtlasEnumeration.Status.INVALIDATED;
                } else {
                    rep.notes.add("DF candidate not present: "
                            + AtlasEnumeration.statusText(sw));
                }
                reports.add(rep);
            }
            if (currentParent < 0) {
                // AID selection reaches the OPUS DF even when FID 0x2000 is
                // not exposed as a selectable child of MF.
                byte[] response = exchange(SELECT_OPUS_AID,
                        "SELECT AID (DF discovery)");
                int sw = AtlasEnumeration.statusWord(response);
                if (isSelectOk(sw)) {
                    FileReport rep = new FileReport(0x2000, -1, "DF/AID");
                    rep.fci = response;
                    rep.statusWord = sw;
                    rep.setFcp(AtlasEnumeration.parseFci(response));
                    rep.type = AtlasEnumeration.FileType.DF;
                    rep.role = "OPUS application DF (SELECT AID)";
                    rep.status = AtlasEnumeration.Status.DF_SKIPPED;
                    reports.add(rep);
                    currentParent = 0x2000;
                }
            }
        }

        private void readDirectoryEf() throws IOException {
            if (!budget("directory 0x0000")) return;
            ensureParent(0x3F00);
            FileReport rep = new FileReport(0x0000, -1, "directory");
            byte[] response = selectFile(0x0000, "SELECT 0000 (directory)");
            int sw = AtlasEnumeration.statusWord(response);
            rep.fci = response;
            rep.statusWord = sw;
            rep.status = AtlasEnumeration.statusFromSw(sw);
            rep.role = "directory / EF list";
            reports.add(rep);
            if (!isSelectOk(sw) && sw != 0x6283) return;

            AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(response);
            rep.setFcp(fcp);
            if (fcp.isDf()) {
                rep.type = AtlasEnumeration.FileType.DF;
                rep.status = AtlasEnumeration.Status.DF_SKIPPED;
                return;
            }
            AtlasEnumeration.Plan dirPlan = fcp.parsed
                    ? AtlasEnumeration.planReads(fcp, 4)
                    : AtlasEnumeration.planFallbackProbe(0);
            if (dirPlan.isEmpty() || !fcp.parsed) {
                byte[] binary = readBinaryEnum(0, AtlasEnumeration.BINARY_CHUNK,
                        "READ BINARY directory");
                int bsw = AtlasEnumeration.statusWord(binary);
                if (isOkWithData(bsw)) {
                    rep.addRecord(0, AtlasEnumeration.dataOnly(binary), bsw);
                } else {
                    rep.notes.add("directory READ BINARY: "
                            + AtlasEnumeration.statusText(bsw));
                }
            } else {
                executePlan(rep, dirPlan);
            }
            byte[] directory = joinedData(rep);
            if (directory.length > 0) {
                card.addExtraData("_directory", directory);
                List<Integer> fids = AtlasEnumeration.parseDirectoryFids(directory);
                directoryFids.addAll(fids);
                rep.decodeSummary = "directory EF list: " + fids.size()
                        + " FID(s)" + (fids.isEmpty() ? " (no parseable C0/C1 list)" : "");
            }
            if (rep.records.isEmpty()) {
                rep.status = AtlasEnumeration.statusFromSw(sw);
            } else {
                rep.status = AtlasEnumeration.Status.FOUND;
            }
        }

        // ---- Candidate scans ----------------------------------------

        private void scanTargetedCandidates() throws IOException {
            List<Integer> candidates = new ArrayList<>();
            candidates.addAll(AtlasEnumeration.knownEfCandidates());
            candidates.addAll(directoryFids);
            for (int hi : MTL_CONTRACT_FILES) candidates.add((hi << 8) | 0x1D);
            // Contract slots between the known Montreal probes (bounded).
            for (int fi = 0; fi < MTL_CONTRACT_FILES.length - 1; fi++) {
                int start = MTL_CONTRACT_FILES[fi] * 256 + 0x1D;
                int end = MTL_CONTRACT_FILES[fi + 1] * 256 + 0x1D;
                for (int fid = start + 0x100; fid < end; fid += 0x100) {
                    candidates.add(fid);
                }
            }
            scanCandidates(candidates);
        }

        private void scanFallbackSweep() throws IOException {
            scanCandidates(AtlasEnumeration.fallbackSweep());
        }

        private void scanCandidates(List<Integer> candidates) throws IOException {
            int total = candidates.size();
            for (int index = 0; index < total; index++) {
                int fid = candidates.get(index);
                if (!scannedFids.add(fid)) continue;
                if (!budget("FID " + hex4(fid))) return;
                reports.add(scanFile(fid));
                if ((index % 20) == 0 || index == total - 1) {
                    notifyEnumerationProgress("Deep enumeration: " + (index + 1)
                            + "/" + total + " (FID " + hex4(fid) + ")");
                }
            }
        }

        private FileReport scanFile(int fid) throws IOException {
            FileReport rep = new FileReport(fid, -1, "FID");
            ensureParent(fid);
            byte[] response = selectFile(fid, "SELECT " + hex4(fid));
            int sw = AtlasEnumeration.statusWord(response);
            rep.fci = response;
            rep.statusWord = sw;
            rep.status = AtlasEnumeration.statusFromSw(sw);
            rep.role = AtlasEnumeration.roleFor(fid, -1);
            if (!isSelectOk(sw) && sw != 0x6283) {
                rep.notes.add(rep.notCapturedReason());
                return rep;
            }

            AtlasEnumeration.Fcp fcp = AtlasEnumeration.parseFci(response, fid);
            rep.setFcp(fcp);
            rep.role = AtlasEnumeration.roleFor(fid, rep.sfi);
            if (fcp.isDf()) {
                rep.type = AtlasEnumeration.FileType.DF;
                rep.status = AtlasEnumeration.Status.DF_SKIPPED;
                return rep;
            }
            if (sw == 0x6283) {
                rep.status = AtlasEnumeration.Status.INVALIDATED;
                rep.notes.add("file invalidated; contents not read");
                return rep;
            }

            AtlasEnumeration.Plan plan = AtlasEnumeration.planReads(
                    fcp, ENUM_MAX_RECORDS);
            if (plan.isEmpty()) {
                plan = AtlasEnumeration.planFallbackProbe(4);
                rep.notes.add("FCI is incomplete; bounded binary+record probe used");
            }
            if (!plan.note.isEmpty()) rep.notes.add(plan.note);
            executePlan(rep, plan);
            if (rep.records.isEmpty()) {
                if (rep.status == AtlasEnumeration.Status.FOUND) {
                    rep.status = AtlasEnumeration.Status.EMPTY;
                }
            } else {
                rep.status = AtlasEnumeration.Status.FOUND;
                rep.decodeSummary = AtlasEnumeration.decodeKnown(
                        fid, rep.sfi, dataList(rep));
            }
            return rep;
        }

        private void executePlan(FileReport rep, AtlasEnumeration.Plan plan)
                throws IOException {
            int lastSw = -1;
            for (int i = 0; i < plan.ops.size(); i++) {
                AtlasEnumeration.ReadOp op = plan.ops.get(i);
                if (op.kind == AtlasEnumeration.ReadOp.Kind.BINARY) {
                    byte[] response = readBinaryEnum(op.offset, op.length,
                            rep.label() + " " + op.label());
                    int sw = AtlasEnumeration.statusWord(response);
                    lastSw = sw;
                    if (isOkWithData(sw)) {
                        rep.addRecord(0, AtlasEnumeration.dataOnly(response), sw);
                        if (sw == 0x6283) break; // end of file
                        // A successful binary read means the file is
                        // transparent; do not run the record probes from the
                        // no-FCI fallback plan.
                        if (i + 1 < plan.ops.size()
                                && plan.ops.get(i + 1).kind
                                == AtlasEnumeration.ReadOp.Kind.RECORD) {
                            break;
                        }
                    } else {
                        rep.notes.add(op.label() + " -> "
                                + AtlasEnumeration.statusText(sw));
                        break;
                    }
                } else {
                    byte[] response = readRecordEnum(op.record, op.sfi,
                            rep.label() + " " + op.label());
                    int sw = AtlasEnumeration.statusWord(response);
                    lastSw = sw;
                    if (isOkWithData(sw)) {
                        rep.addRecord(op.record,
                                AtlasEnumeration.dataOnly(response), sw);
                        if (sw == 0x6283) break; // last record
                    } else {
                        rep.notes.add(op.label() + " -> "
                                + AtlasEnumeration.statusText(sw));
                        break;
                    }
                }
            }
            if (rep.records.isEmpty() && lastSw >= 0) {
                rep.status = AtlasEnumeration.statusFromSw(lastSw);
            }
        }

        // ---- Read rule (SFI records without a SELECT) -----------------

        private void readReadRuleReports() throws IOException {
            ensureParent(0x3F00);
            boolean anyCached = false;
            for (int[] file : READ_RULE_FILES) {
                if (card.getExtraData().containsKey(String.format(Locale.US,
                        "sfi_%02X_rec1", file[0]))) {
                    anyCached = true;
                    break;
                }
            }
            if (!anyCached) {
                // Same context as the recovered read rule: the exercise is
                // attempted again under SELECT AID + SELECT MF.
                byte[] aid = exchange(SELECT_OPUS_AID, "SELECT AID (read rule)");
                if (isSelectOk(AtlasEnumeration.statusWord(aid))) {
                    exchange(SELECT_MF, "SELECT MF (read rule)");
                    currentParent = 0x3F00;
                }
            }
            for (int[] file : READ_RULE_FILES) {
                int sfi = file[0];
                int expected = file[1];
                FileReport rep = new FileReport(-1, sfi, "read-rule");
                rep.role = AtlasEnumeration.roleFor(-1, sfi);
                rep.type = AtlasEnumeration.FileType.FIXED_RECORD;
                rep.recordCount = expected;
                rep.recordLength = 29;
                rep.fileSize = expected * 29;

                // The normal read already populated sfi_XX_recN.  Reuse those
                // bytes instead of issuing duplicate APDUs.
                for (int rec = 1; rec <= expected; rec++) {
                    byte[] cached = card.getExtraData().get(
                            String.format(Locale.US, "sfi_%02X_rec%d", sfi, rec));
                    if (cached != null && cached.length > 0) {
                        rep.addRecord(rec, cached, 0x9000);
                    }
                }

                int lastSw = -1;
                if (rep.records.isEmpty()) {
                    for (int rec = 1; rec <= expected; rec++) {
                        byte[] response = readRecordEnum(rec, sfi,
                                String.format(Locale.US,
                                        "READ RECORD SFI %02X rec %d", sfi, rec));
                        int sw = AtlasEnumeration.statusWord(response);
                        lastSw = sw;
                        if (isOkWithData(sw)) {
                            rep.addRecord(rec, AtlasEnumeration.dataOnly(response), sw);
                        } else {
                            rep.notes.add("rec " + rec + " -> "
                                    + AtlasEnumeration.statusText(sw));
                            break;
                        }
                    }
                }
                if (!rep.records.isEmpty()) {
                    rep.status = AtlasEnumeration.Status.FOUND;
                    rep.decodeSummary = AtlasEnumeration.decodeKnown(
                            -1, sfi, dataList(rep));
                } else {
                    rep.status = lastSw >= 0
                            ? AtlasEnumeration.statusFromSw(lastSw)
                            : AtlasEnumeration.Status.NOT_READ;
                    rep.notes.add(rep.notCapturedReason());
                }
                reports.add(rep);
            }
        }

        private boolean isRecognized() {
            for (AtlasEnumeration.FileReport rep : reports) {
                if (rep.source.startsWith("read-rule") && rep.readRecordCount() > 0) {
                    return true;
                }
                if (rep.fid > 0 && !rep.isDf()
                        && (rep.status == AtlasEnumeration.Status.FOUND
                        || rep.status == AtlasEnumeration.Status.EMPTY)) {
                    return true;
                }
            }
            return false;
        }

        // ---- I/O -----------------------------------------------------

        private boolean budget(String what) {
            if (probes >= ENUM_MAX_PROBES) {
                aborted = true;
                abortReason = "probe budget exhausted before " + what;
                trace.append("[enumeration] probe budget exhausted at ").append(what)
                        .append('\n');
                return false;
            }
            probes++;
            return true;
        }

        private void ensureParent(int fid) throws IOException {
            if (selectionLost) {
                selectionLost = false;
                currentParent = -1;
            }
            int wanted = parentFor(fid);
            if (currentParent == wanted) return;
            if (wanted == 0x2000) {
                byte[] response = selectFile(0x2000, "SELECT DF 2000 (parent)");
                if (isSelectOk(AtlasEnumeration.statusWord(response))) {
                    currentParent = 0x2000;
                    return;
                }
                response = exchange(SELECT_OPUS_AID, "SELECT AID (parent)");
                if (isSelectOk(AtlasEnumeration.statusWord(response))) {
                    currentParent = 0x2000;
                    return;
                }
            }
            byte[] response = exchange(SELECT_MF, "SELECT MF (parent)");
            if (isSelectOk(AtlasEnumeration.statusWord(response))
                    || AtlasEnumeration.statusWord(response) == 0x6283) {
                currentParent = 0x3F00;
            }
        }

        private byte[] selectFile(int fid, String label) throws IOException {
            byte[] cmd = new byte[]{0x00, (byte) 0xA4, 0x00, 0x00, 0x02,
                    (byte) (fid >> 8), (byte) (fid & 0xFF)};
            byte[] response = exchange(cmd, label);
            int sw = AtlasEnumeration.statusWord(response);
            if (sw == 0x6D00 || sw == 0x6E00 || sw == 0x6A81) {
                byte[] calypso = cmd.clone();
                calypso[0] = (byte) 0x94;
                response = exchange(calypso, label + " (CLA 94)");
            }
            return response;
        }

        private byte[] readBinaryEnum(int offset, int length, String label)
                throws IOException {
            int le = length >= 0x100 ? 0 : length;
            byte[] cmd = new byte[]{0x00, (byte) 0xB0,
                    (byte) ((offset >> 8) & 0xFF), (byte) (offset & 0xFF),
                    (byte) le};
            byte[] response = exchange(cmd, label);
            int sw = AtlasEnumeration.statusWord(response);
            if (sw == 0x6D00 || sw == 0x6E00) {
                byte[] calypso = cmd.clone();
                calypso[0] = (byte) 0x94;
                response = exchange(calypso, label + " (CLA 94)");
            }
            return response;
        }

        private byte[] readRecordEnum(int record, int sfi, String label)
                throws IOException {
            if (sfi > 0) {
                byte[] response = exchange(readRecordSfi(record, sfi), label);
                int sw = AtlasEnumeration.statusWord(response);
                if (!isOkWithData(sw)) {
                    byte[] retry = exchange(readRecordSfiMode4(record, sfi),
                            label + " (P2 mode 4)");
                    if (isOkWithData(AtlasEnumeration.statusWord(retry))) {
                        return retry;
                    }
                }
                return response;
            }
            return exchange(new byte[]{0x00, (byte) 0xB2, (byte) record, 0x04, 0x00},
                    label);
        }

        /** One transceive attempt, reconnecting once on tag loss / I/O. */
        private byte[] exchangeOnce(byte[] command, String label) throws IOException {
            try {
                byte[] response = iso.transceive(command);
                appendApdu(trace, label, command, response);
                if (response == null) throw new IOException("null response");
                return response;
            } catch (TagLostException e) {
                appendApdu(trace, label + " [TAG LOST]", command, null);
                reconnect("tag lost: " + e.getMessage());
                return afterReconnect(command, label);
            } catch (IOException e) {
                appendApdu(trace, label + " [IO]", command, null);
                reconnect(e.getMessage());
                return afterReconnect(command, label);
            }
        }

        private byte[] afterReconnect(byte[] command, String label) throws IOException {
            if (!safeAfterReconnect(command)) {
                throw new EnumAbort("tag lost during a selection-dependent command: "
                        + label);
            }
            try {
                byte[] response = iso.transceive(command);
                appendApdu(trace, label + " [retry]", command, response);
                if (response == null) throw new IOException("null response");
                return response;
            } catch (IOException e) {
                throw new EnumAbort("tag lost / retry failed: " + e.getMessage());
            }
        }

        private void reconnect(String why) throws EnumAbort {
            String reason = why == null || why.isEmpty() ? "I/O error" : why;
            notifyEnumerationProgress("Deep enumeration: " + reason
                    + " - reconnecting");
            try {
                iso.close();
                iso.connect();
                iso.setTimeout(ENUM_PROBE_TIMEOUT_MS);
                selectionLost = true;
                currentParent = -1;
                trace.append("[enumeration] reconnected after ").append(reason)
                        .append('\n');
            } catch (Exception e) {
                throw new EnumAbort("tag lost / reconnect failed: "
                        + reason + " / " + e);
            }
        }

        /** Normalise 61xx / 6Cxx responses before returning them. */
        private byte[] exchange(byte[] command, String label) throws IOException {
            byte[] response = exchangeOnce(command, label);
            for (int guard = 0; guard < 4; guard++) {
                int sw = AtlasEnumeration.statusWord(response);
                if ((sw & 0xFF00) == 0x6100) {
                    int le = sw & 0xFF;
                    byte[] get = new byte[]{0x00, (byte) 0xC0, 0x00, 0x00, (byte) le};
                    byte[] more = exchangeOnce(get, label + " (GET RESPONSE)");
                    response = concat(AtlasEnumeration.dataOnly(response), more);
                } else if ((sw & 0xFF00) == 0x6C00 && command.length >= 5) {
                    byte[] retry = command.clone();
                    retry[retry.length - 1] = (byte) (sw & 0xFF);
                    response = exchangeOnce(retry, label + " (Le corrected)");
                } else {
                    break;
                }
            }
            return response;
        }

        private void restoreSelection() {
            try {
                byte[] response = iso.transceive(SELECT_MF);
                appendApdu(trace, "SELECT MF (restore selection)", SELECT_MF, response);
            } catch (Exception e) {
                trace.append("[enumeration] selection restore failed: ")
                        .append(e).append('\n');
            }
        }

        private void restoreTimeout() {
            try {
                if (oldTimeout > 0) iso.setTimeout(oldTimeout);
            } catch (Exception ignored) {
            }
        }

        // ---- Results ------------------------------------------------

        private void publish() {
            String summary = AtlasEnumeration.summary(reports, probes, aborted,
                    abortReason);
            String report = AtlasEnumeration.report(reports, summary, aborted,
                    abortReason);
            if (report.length() > ENUM_REPORT_CHARS) {
                report = report.substring(0, ENUM_REPORT_CHARS)
                        + "\n[enumeration report truncated]\n";
            }
            card.addExtraData("_enum_summary",
                    summary.getBytes(StandardCharsets.UTF_8));
            card.addExtraData("_enum_report",
                    report.getBytes(StandardCharsets.UTF_8));
            card.addExtraData("_enum_probes",
                    Integer.toString(probes).getBytes(StandardCharsets.UTF_8));
            card.addExtraData("_enum_files",
                    AtlasEnumeration.filesJson(reports).getBytes(StandardCharsets.UTF_8));

            StringBuilder found = new StringBuilder();
            for (AtlasEnumeration.FileReport rep : reports) {
                if (rep.fid >= 0) {
                    card.addExtraData(String.format(Locale.US, "enum_%04X", rep.fid),
                            rep.line().getBytes(StandardCharsets.UTF_8));
                    addExtra(card, String.format(Locale.US, "_fci_%04X", rep.fid),
                            rep.fci);
                } else {
                    card.addExtraData(String.format(Locale.US, "enum_sfi_%02X", rep.sfi),
                            rep.line().getBytes(StandardCharsets.UTF_8));
                }
                if (rep.fid > 0 && !rep.isDf()
                        && (rep.status == AtlasEnumeration.Status.FOUND
                        || rep.status == AtlasEnumeration.Status.EMPTY)) {
                    if (found.length() > 0) found.append(',');
                    found.append(String.format(Locale.US, "%04X", rep.fid));
                }
                storeRecords(rep);
            }
            card.addExtraData("_found_files",
                    found.toString().getBytes(StandardCharsets.UTF_8));
        }

        private void storeRecords(AtlasEnumeration.FileReport rep) {
            List<byte[]> data = new ArrayList<>();
            for (AtlasEnumeration.RecordEntry record : rep.records) {
                if (record.data.length == 0) continue;
                data.add(record.data);
                String key = rep.fid >= 0
                        ? String.format(Locale.US, "enum_%04X_rec%d", rep.fid,
                        record.record <= 0 ? 0 : record.record)
                        : String.format(Locale.US, "enum_sfi_%02X_rec%d", rep.sfi,
                        record.record <= 0 ? 0 : record.record);
                card.addExtraData(key, record.data);
                // Keep the legacy raw keys working for the existing view.
                if (rep.fid >= 0 && record.record == 1) {
                    addExtraIfAbsent(card,
                            String.format(Locale.US, "f%04X", rep.fid), record.data);
                }
                if (rep.fid < 0 && record.record > 0) {
                    addExtraIfAbsent(card,
                            String.format(Locale.US, "sfi_%02X_rec%d", rep.sfi,
                                    record.record), record.data);
                }
            }
            if (data.isEmpty()) return;
            byte[] first = data.get(0);
            if (rep.fid == 0x2001 || rep.sfi == 0x07) {
                addExtraIfAbsent(card, "_environment", first);
                addExtraIfAbsent(card, "_readrule_environment", first);
            }
            if (rep.sfi == 0x1E) addExtraIfAbsent(card, "_bcl", first);
            if (rep.sfi == 0x19) addExtraIfAbsent(card, "_readrule_counters", first);
            if (rep.sfi == 0x09 || rep.fid == 0x2010) {
                for (int i = 0; i < data.size(); i++) {
                    addExtraIfAbsent(card, "_readrule_event_" + (i + 1), data.get(i));
                }
            }
            if (rep.sfi == 0x08) {
                for (int i = 0; i < data.size(); i++) {
                    addExtraIfAbsent(card, "_readrule_contract_" + (i + 1),
                            data.get(i));
                }
            }
            if (rep.fid >= 0x202A && rep.fid <= 0x202F) {
                addExtraIfAbsent(card,
                        String.format(Locale.US, "contract_%04X", rep.fid), first);
            }
            if (rep.fid == 0x2020) {
                for (int i = 0; i < data.size(); i++) {
                    addExtraIfAbsent(card, "contract_2020_rec" + (i + 1), data.get(i));
                }
            }
        }
    }

    private static int parentFor(int fid) {
        return (fid & 0xFF00) == 0x2000 ? 0x2000 : 0x3F00;
    }

    private static String dfRole(int fid) {
        switch (fid) {
            case 0x3F00: return "MF (master file)";
            case 0x3F02: return "Calypso application DF";
            case 0x2000: return "OPUS application DF";
            default: return "DF";
        }
    }

    private static boolean isSelectOk(int sw) {
        return sw == 0x9000;
    }

    private static boolean isOkWithData(int sw) {
        return sw == 0x9000 || ((sw & 0xFF00) == 0x6200);
    }

    private static String hex4(int value) {
        return String.format(Locale.US, "%04X", value);
    }

    private static byte[] concat(byte[] first, byte[] second) {
        if (first == null) return second == null ? new byte[0] : second;
        if (second == null) return first;
        byte[] out = new byte[first.length + second.length];
        System.arraycopy(first, 0, out, 0, first.length);
        System.arraycopy(second, 0, out, first.length, second.length);
        return out;
    }

    private static List<byte[]> dataList(AtlasEnumeration.FileReport rep) {
        List<byte[]> out = new ArrayList<>();
        for (AtlasEnumeration.RecordEntry record : rep.records) {
            if (record.data.length > 0) out.add(record.data);
        }
        return out;
    }

    private static byte[] joinedData(AtlasEnumeration.FileReport rep) {
        List<byte[]> data = dataList(rep);
        int total = 0;
        for (byte[] d : data) total += d.length;
        byte[] out = new byte[total];
        int pos = 0;
        for (byte[] d : data) {
            System.arraycopy(d, 0, out, pos, d.length);
            pos += d.length;
        }
        return out;
    }

    private static void addExtraIfAbsent(Card card, String key, byte[] value) {
        if (value == null || value.length == 0) return;
        if (!card.getExtraData().containsKey(key)) {
            card.addExtraData(key, value);
        }
    }

    private static byte[] readRecordSfiMode4(int rec, int sfi) {
        return new byte[]{0x00, (byte) 0xB2, (byte) rec,
                (byte) (((sfi << 3) | 0x04) & 0xFF), 0x00};
    }

    /**
     * A command can be retried after a reconnect only if it is a SELECT, a
     * GET RESPONSE or an SFI-addressed READ RECORD.  A binary/record read
     * that depends on the previously selected EF must abort instead of
     * returning data from whatever file happens to be current after reset.
     */
    private static boolean safeAfterReconnect(byte[] command) {
        if (command == null || command.length < 2) return false;
        int ins = command[1] & 0xFF;
        if (ins == 0xA4 || ins == 0xC0) return true;
        if (ins == 0xB2 && command.length >= 4) {
            return ((command[3] & 0xFF) >> 3) != 0;
        }
        return false;
    }

}
