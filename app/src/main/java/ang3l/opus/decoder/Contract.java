package ang3l.opus.decoder;

import android.content.Context;
import android.content.res.XmlResourceParser;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;

import java.io.InputStream;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Created by etienned on 12/28/16.
 */
public class Contract implements Serializable {
    public static final String TAG = "Contract";
    private boolean m_Subscription;
    private boolean m_Valid;
    private int m_nbTicket;
    private int m_operatorId;
    private int m_operatorIdRaw;
    private String m_operatorName;
    private int m_logoId;
    private Calendar m_ValidityDate;
    private int productCode;
    private int contractGeneralBitmap;
    private int contractProvider;
    private int contractTariff;
    private int saleAgent;
    private int usedCounter;
    private int useLimit;
    private int score;
    private Calendar saleDate;
    private int contractContext;
    private String rawHex; // full raw hex of the contract record

    // Validity bitmap details (kept for the ATLAS diagnostic view).
    private Calendar m_ValidityStart;
    private Calendar m_ValidityEnd;
    private int m_ValidityBitmap = -1;
    private int m_DataBitmap = -1;
    private int m_StartDays = -1;
    private int m_EndDays = -1;
    private String decodeError;

    // Recovered OPUS contract/ticket bitfields (see AtlasContract).
    private AtlasContract.Fields m_AtlasFields;
    private int m_ContractStatus = -1;
    private int m_TicketCountLE16;
    private String m_TicketSlotHex;
    private String m_TicketValidityHex;
    private String m_TicketTailHex;

    // G15.17 / G15.18 MIFARE FixedArea extras.  -1/null means "not a MIFARE
    // record" or "not present"; they never change the OPUS path.
    private int m_ProductNumber14 = -1;
    private int m_Network6 = -1;
    private int m_BitTest = -1;
    private int m_Seller7 = -1;
    private int m_DdvDays = -1;
    private int m_DluDays = -1;
    private Calendar m_Ddv;
    private Calendar m_Dlu;
    private boolean m_Page3TicketBitmapDecoded = true;
    private boolean m_Page3CapabilityContainer;
    private String m_OperatorRole;

    public int getContractProvider() { return contractProvider; }
    public int getContractGeneralBitmap() { return contractGeneralBitmap; }
    public int getContractTariff() { return contractTariff; }
    public int getSaleAgent() { return saleAgent; }
    public int getUsedCounter() { return usedCounter; }
    public int getUseLimit() { return useLimit; }
    public int getScore() { return score; }
    public Calendar getSaleDate() { return saleDate; }
    public int getContractContext() { return contractContext; }
    public String getRawHex() { return rawHex; }
    public Calendar getValidityStart() { return m_ValidityStart; }
    public Calendar getValidityEnd() { return m_ValidityEnd; }
    public int getValidityBitmap() { return m_ValidityBitmap; }
    public int getDataBitmap() { return m_DataBitmap; }
    public int getStartDays() { return m_StartDays; }
    public int getEndDays() { return m_EndDays; }
    public String getDecodeError() { return decodeError; }

    /** Recovered OPUS contract/ticket bitfields; never null for OPUS cards. */
    public AtlasContract.Fields getAtlasFields() { return m_AtlasFields; }

    /** 9-bit ContractDataBitmap from the recovered contract details. */
    public int getContractDataBitmap() {
        return m_AtlasFields == null || m_AtlasFields.contractDataBitmap == null
                ? -1 : m_AtlasFields.contractDataBitmap;
    }

    /** 4-bit ContractBitmap (provider/tariff/validity/details presence). */
    public int getContractBitmap() {
        return m_AtlasFields == null ? -1 : m_AtlasFields.contractBitmap;
    }

    /** Contract status: 0 unused, 1 started, 0xFF expired, -1 unknown. */
    public int getContractStatus() { return m_ContractStatus; }

    public String getContractStatusName() {
        return m_AtlasFields == null ? null : m_AtlasFields.statusName();
    }

    public int getCounterBits() {
        return m_AtlasFields == null || m_AtlasFields.counterBits == null
                ? -1 : m_AtlasFields.counterBits;
    }

    public String getContractUnknownCHex() {
        return m_AtlasFields == null ? null : m_AtlasFields.unknownCHex;
    }

    public String getContractUnknownDHex() {
        return m_AtlasFields == null ? null : m_AtlasFields.unknownDHex;
    }

    public int getTicketCount() {
        return m_AtlasFields == null ? m_nbTicket : m_AtlasFields.ticketCount;
    }

    public int getTicketCountLittleEndian16() { return m_TicketCountLE16; }

    public String getTicketSlotHex() { return m_TicketSlotHex; }

    public String getTicketValidityHex() { return m_TicketValidityHex; }

    public String getTicketTailHex() { return m_TicketTailHex; }

    public String getTicketSummary() {
        return m_AtlasFields == null ? null : m_AtlasFields.ticketSlotSummary();
    }

    // ---- G15.17 / G15.18 MIFARE FixedArea getters ----

    /** Real 14-bit {@code NumeroProduit}; -1 for OPUS records. */
    public int getProductNumber14() { return m_ProductNumber14; }

    /**
     * Code used for the product-name lookup.
     *
     * <p>OPUS stores the product directly as {@code ContractTariff} (the
     * server catalog's {@code contractCode}).  MIFARE page 5 packs a 4-bit
     * mask + the 14-bit {@code NumeroProduit} + an operator/seller byte; the
     * legacy 16-bit code is {@code (mask << 12) | (product14 >> 2)} and is
     * <b>not</b> a server-catalog key.  The catalog is keyed by the 14-bit
     * product, so MIFARE must look up {@link #getProductNumber14()} while
     * OPUS keeps using {@link #getProductCode()}.
     */
    public int getProductLookupCode() {
        return m_ProductNumber14 >= 0 ? m_ProductNumber14 : productCode;
    }

    private int productTripCount() {
        return productTripCountForTitle(getProductName());
    }

    /**
     * Total trips encoded by a product title, or -1 when the title does not
     * name a trip count.  MIFARE page 3 is an OTP bitmap: when it is all zero
     * no ticket has been consumed, so the remaining count is the product's
     * total (e.g. "ZoneA 2trips*" -> 2).  Time-based titles return 0.
     */
    static int productTripCountForTitle(String name) {
        if (name == null) return -1;
        String n = name.toLowerCase(Locale.US);
        if (n.contains("unlimit") || n.contains(" day") || n.contains("days")
                || n.contains("month")) {
            return 0;
        }
        Matcher m = Pattern.compile(
                "(\\d+)[\\s-]*(?:trips?|passages?|billets?|free|tickets?|tick)")
                .matcher(n);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        if (n.contains("regular ticket")) return 1;
        return -1;
    }

    /** Recovered 6/1/7 network/BitTest/seller split; -1 for OPUS. */
    public int getNetwork6() { return m_Network6; }
    public int getBitTest() { return m_BitTest; }
    public int getSeller7() { return m_Seller7; }

    /** FixedArea DDV (validity start) as a 1997-based day count; -1 if absent. */
    public int getDdvDays() { return m_DdvDays; }
    /** FixedArea DLU (validity end) as a 1997-based day count; -1 if absent. */
    public int getDluDays() { return m_DluDays; }
    public Calendar getDdv() { return m_Ddv; }
    public Calendar getDlu() { return m_Dlu; }
    public boolean hasDdv() { return m_DdvDays > 0; }
    public boolean hasDlu() { return m_DluDays > 0; }

    /** True when page 3 was decoded as the OTP ticket bitmap. */
    public boolean isPage3TicketBitmapDecoded() { return m_Page3TicketBitmapDecoded; }

    /** True when page 3 is an NTAG Capability Container, not a ticket bitmap. */
    public boolean isPage3CapabilityContainer() { return m_Page3CapabilityContainer; }

    /**
     * Role of the operator value used for the product lookup.  OPUS records
     * use {@code ContractProvider}; MIFARE records use the FixedArea
     * network/issuer value (which is not necessarily the trip operator).
     */
    public String getOperatorRole() { return m_OperatorRole; }

    public Contract(byte[] subscriptionData, byte[] ticketData){ // OPUS
        if (subscriptionData == null) subscriptionData = new byte[0];
        // Store raw hex
        StringBuilder hex = new StringBuilder();
        for (byte b : subscriptionData) hex.append(String.format("%02X", b));
        rawHex = hex.toString();

        // Recovered OPUS contract/ticket layout (AtlasContract).  The legacy
        // fields below are kept for the existing screens; the recovered
        // fields are exposed through the new getters.
        m_AtlasFields = AtlasContract.decode(subscriptionData, ticketData);
        applyAtlasFields();
        if (m_AtlasFields != null && m_AtlasFields.provider != null) {
            m_OperatorRole = "ContractProvider (Atlas recovered contract field)";
        }

        // The fixed bit layout needs at least the 7-bit general bitmap, the
        // 8-bit operator and the 16-bit tariff (4 bytes).  Refuse shorter
        // records instead of letting bytesToInt() throw on the reader thread.
        if (subscriptionData.length < 4) {
            decodeError = "contract record is only " + subscriptionData.length
                    + " bytes; the fixed layout needs at least 4";
            return;
        }

        m_operatorId = Utils.bytesToInt(subscriptionData, 9, 8);
        m_operatorIdRaw = m_operatorId;
        
        // Spirtech alias_Contract format — full bit-by-bit decode:
        int offset = 0;
        
        // 1. ContractGeneralBitmap (7 bits)
        int genBitmap = Utils.bytesToInt(subscriptionData, offset, 7);
        contractGeneralBitmap = genBitmap;
        offset += 7;
        
        // 2. ContractProvider (8 bits, conditional on bitmap bit 0)
        if ((genBitmap & 0x01) != 0) {
            contractProvider = Utils.bytesToInt(subscriptionData, offset, 8);
            // The operator id is the 8-bit field at bit 9 (matches the
            // operators.xml ids and the fixture expectations).  Only fall
            // back to ContractProvider when that field is empty.
            if (contractProvider != 0 && m_operatorId == 0) m_operatorId = contractProvider;
            offset += 8;
        } else {
            offset += 8;
        }
        
        // 3. ContractTariff (16 bits, conditional on bitmap bit 1)
        if ((genBitmap & 0x02) != 0) {
            contractTariff = Utils.bytesToInt(subscriptionData, offset, 16);
            this.productCode = contractTariff;
            offset += 16;
        } else {
            offset += 16;
        }
        
        // 4. ContractValidityInfoBitmap (2 bits)
        int validBitmap = Utils.bytesToInt(subscriptionData, offset, 2); offset += 2;
        m_ValidityBitmap = validBitmap;
        
        // 5. ContractValidityStartDate (14 bits, conditional on valid bitmap bit 0)
        if ((validBitmap & 0x01) != 0 && subscriptionData.length * 8 >= offset + 14) {
            int startDays = Utils.bytesToInt(subscriptionData, offset, 14);
            m_StartDays = startDays;
            if (startDays > 0) {
                m_ValidityStart = Utils.intToDateTime(startDays, 0);
                m_ValidityDate = m_ValidityStart;
            }
            offset += 14;
        } else { offset += 14; }
        
        // 6. ContractValidityEndDate (14 bits, conditional on valid bitmap bit 1)
        if ((validBitmap & 0x02) != 0 && subscriptionData.length * 8 >= offset + 14) {
            int endDays = Utils.bytesToInt(subscriptionData, offset, 14);
            m_EndDays = endDays;
            if (endDays > 0) {
                m_ValidityEnd = Utils.intToDateTime(endDays, 0);
            }
            // Store the end date as the displayed validity date when present
            // (matches the OPUS card fixture expectations); otherwise keep
            // the start date.
            if (endDays > 0) {
                m_ValidityDate = m_ValidityEnd;
            }
            offset += 14;
        } else { offset += 14; }
        
        // 7. ContractDataBitmap (9 bits)
        int dataBitmap = Utils.bytesToInt(subscriptionData, offset, 9); offset += 9;
        m_DataBitmap = dataBitmap;
        
        // 8-13. Remaining Spirtech data fields (always present):
        if (subscriptionData.length * 8 < offset + 6 + 6 + 6 + 6 + 14 + 8) {
            decodeError = "contract record is " + subscriptionData.length
                    + " bytes; truncated before the sale/use fields";
            return;
        }
        // SaleAgent: 6 bits
        saleAgent = Utils.bytesToInt(subscriptionData, offset, 6); offset += 6;
        // ContractUsedCounter: 6 bits
        usedCounter = Utils.bytesToInt(subscriptionData, offset, 6); offset += 6;
        // ContractUseLimit: 6 bits
        useLimit = Utils.bytesToInt(subscriptionData, offset, 6); offset += 6;
        // Score: 6 bits
        score = Utils.bytesToInt(subscriptionData, offset, 6); offset += 6;
        // ContractSaleDate: 14 bits
        int saleDays = Utils.bytesToInt(subscriptionData, offset, 14);
        if (saleDays > 0) saleDate = Utils.intToDateTime(saleDays, 0);
        offset += 14;
        // ContractContext: 8 bits
        contractContext = Utils.bytesToInt(subscriptionData, offset, 8); offset += 8;
        
        // Determine ticket/subscription type from remaining data
        if(Utils.bytesToInt(subscriptionData, 40, 16) == 0){
            // Ticket
            m_Subscription = false;
            if (ticketData == null || ticketData.length * 8 < 24) {
                decodeError = "ticket record is "
                        + (ticketData == null ? 0 : ticketData.length)
                        + " bytes; the ticket count needs at least 3";
                m_nbTicket = 0;
            } else {
                m_nbTicket = Utils.bytesToInt(ticketData, 16, 8);
            }
            m_Valid = (m_nbTicket > 0);
            // Check ValidityEndDate for ticket expiry too (0 days = no expiry set)
            if (m_Valid && m_ValidityDate != null) {
                Calendar today = Calendar.getInstance();
                // Skip epoch dates (1997-01-01 = day 0, means no expiry)
                if (m_ValidityDate.get(Calendar.YEAR) > 1997) {
                    m_Valid = m_ValidityDate.compareTo(today) > 0;
                }
            }
        }
        else{
            // Subscription
            m_Subscription = true;
            Calendar today = Calendar.getInstance();
            int days = Utils.bytesToInt(subscriptionData, 47, 14);
            m_ValidityDate = Utils.intToDateTime(days, 0);
            m_Valid = (m_ValidityDate.compareTo(today) > 0);
        }
        applyAtlasFields();
    }

    /**
     * Copy the recovered AtlasContract fields into the legacy Contract
     * members.  Called at the start and at the end of the OPUS constructor so
     * the recovered sale date/status win over the legacy misaligned guesses.
     */
    private void applyAtlasFields() {
        if (m_AtlasFields == null) return;
        if (m_AtlasFields.contractDataBitmap != null) {
            m_DataBitmap = m_AtlasFields.contractDataBitmap;
        }
        if (m_AtlasFields.saleDateDays != null) {
            saleDate = Utils.intToDateTime(m_AtlasFields.saleDateDays,
                    m_AtlasFields.saleTimeMinutes == null
                            ? 0 : m_AtlasFields.saleTimeMinutes);
        }
        if (m_AtlasFields.status != null) {
            m_ContractStatus = m_AtlasFields.status;
        }
        m_TicketCountLE16 = m_AtlasFields.ticketCountLittleEndian16;
        m_TicketSlotHex = m_AtlasFields.ticketSlotHex;
        m_TicketValidityHex = m_AtlasFields.ticketValidityHex;
        m_TicketTailHex = m_AtlasFields.ticketTailHex;
    }

    /** Legacy MIFARE constructor: no page 6, page 3 is an OTP bitmap. */
    public Contract(byte[] page3, byte[] page4, byte[] page5, byte[] page10) { // Mifare
        this(page3, page4, page5, null, page10, true);
    }

    /** MIFARE constructor with the FixedArea page 6 (DDV/DLU). */
    public Contract(byte[] page3, byte[] page4, byte[] page5, byte[] page6,
                    byte[] page10) {
        this(page3, page4, page5, page6, page10, true);
    }

    /**
     * MIFARE constructor.
     *
     * @param page3TicketBitmap when false, page 3 is an NTAG Capability
     *        Container (GET_VERSION family 0x04) and must not be decoded as
     *        the OTP ticket bitmap.  The classic/no-GET_VERSION path passes
     *        {@code true}, so its behaviour is unchanged (G15.10).
     */
    public Contract(byte[] page3, byte[] page4, byte[] page5, byte[] page6,
                    byte[] page10, boolean page3TicketBitmap) { // Mifare
        m_nbTicket = 0;
        m_Subscription = false;
        m_operatorId = Utils.bytesToInt(page5, 18, 8);
        m_operatorIdRaw = m_operatorId;
        m_OperatorRole = "issuer/network (FixedArea b18-25 = network/BitTest/seller;"
                + " not necessarily the trip operator)";

        // G15.18: the real 14-bit product number and the recovered 6/1/7
        // network/BitTest/seller split, alongside the legacy collapsed code.
        m_ProductNumber14 = AtlasFiles.mifareProductNumber14(page5);
        m_Network6 = AtlasFiles.mifareNetwork(page5);
        m_BitTest = AtlasFiles.mifareBitTest(page5);
        m_Seller7 = AtlasFiles.mifareSeller(page5);

        // G15.17: DDV/DLU live in the FixedArea page 6 (FA bits 32-59).
        if (page6 != null && page6.length >= 4) {
            int ddv = AtlasFiles.mifareDdvDays(page6);
            int dlu = AtlasFiles.mifareDluDays(page6);
            // 0 means "not set" in the FixedArea; expose -1 rather than an
            // epoch date or a spurious 1997-01-01.
            m_DdvDays = ddv > 0 ? ddv : -1;
            m_DluDays = dlu > 0 ? dlu : -1;
            if (m_DdvDays > 0) {
                m_Ddv = Utils.intToDateTime(m_DdvDays, 0);
                m_ValidityStart = m_Ddv;
            }
            if (m_DluDays > 0) {
                m_Dlu = Utils.intToDateTime(m_DluDays, 0);
                m_ValidityEnd = m_Dlu;
            }
        }

        // Extract product code from page 5 bytes 0-1 (legacy collapsed code).
        this.productCode = ((page5[0] & 0xFF) << 8) | (page5[1] & 0xFF);

        if (!page3TicketBitmap) {
            // NTAG: page 3 is E1 10 xx 00 (Capability Container), not OTP.
            // Keep the raw product/DDV/DLU; do not invent a ticket count.
            m_Page3TicketBitmapDecoded = false;
            m_Page3CapabilityContainer = true;
            m_nbTicket = 0;
            m_Valid = false;
            return;
        }

        if (sameHex(page3, "00000000")) {
            if (!sameHex(page10, "00000000")) {
                // Carte neuve (page 3 zeroed, page 10 has ticket count)
                m_nbTicket = page10[2] & 0x80 >> 7 |
                        (page10[1] & 0x0F) << 1;
                if ((sameHex(page4, "00010001"))
                        &&  m_nbTicket != 0) {
                    m_nbTicket -= 1;
                }
                m_Valid = m_nbTicket > 0;
            } else {
                // Page 3 zeroed, page 10 zeroed — no bitmap info
                // Use product code to determine ticket count
                m_Valid = true;
            }
        }
        else if (sameHex(page3, "80000000")){
            // Subscription
            m_Subscription = true;
            m_Valid = false;
        }
        else{
            // Card used — count unused tickets from page 3 bitmap
            m_Valid = true;
            while(m_nbTicket < 32 && Utils.bytesToInt(page3,31 - m_nbTicket, 1) == 0){
                m_nbTicket += 1;
            }
        }

        // Page 3 is the NXP OTP ticket bitmap.  When it is all zero no ticket
        // has been consumed, so the remaining count is the product's total.
        // The old page10 heuristic returned 0 for a full 2-trip card.
        int productTrips = productTripCount();
        if (productTrips > 0) {
            if (sameHex(page3, "00000000")) {
                m_nbTicket = productTrips;
                m_Valid = true;
            } else if (m_nbTicket > productTrips) {
                m_nbTicket = productTrips;
            }
        }

        // For known single-trip products, cap ticket count at 1
        // Bit 31 of page 3 = 0 means trip available, 1 means used
        if (getProductName(m_operatorId, getProductLookupCode()).toLowerCase().contains("1trip")) {
            int bit31 = Utils.bytesToInt(page3, 31, 1);
            m_nbTicket = bit31 == 0 ? 1 : 0;
            m_Valid = m_nbTicket > 0;
        }
    }

    private static boolean sameHex(byte[] data, String hex) {
        return data != null && Arrays.equals(data, Utils.HexStringToByteArray(hex));
    }

    public boolean isValid() {
        return m_Valid;
    }

    public void setLogoFromXml(Context ctx){
        String node = "";
        String logo = "";
        m_operatorName = "";
        XmlResourceParser operatorXml = ctx.getResources().getXml(R.xml.operators);
        try {
            int event = operatorXml.getEventType();
            outerloop:
            while (event != XmlPullParser.END_DOCUMENT){
                switch (event) {
                    case XmlPullParser.START_TAG:
                        node = operatorXml.getName();
                        if(node.equals("operator")) {
                            if (operatorXml.getAttributeValue(null, "id").equals("" + m_operatorId)) {
                                logo = operatorXml.getAttributeValue(null, "logo");
                                m_operatorName = operatorXml.getAttributeValue(null, "name");
                                break outerloop;
                            }
                        }
                        break;
                }
                event = operatorXml.next();
            }
        } catch (Exception e) {
            Log.e("CardActivity", "Error parsing stations XML file: " + e.getMessage());
        }

        m_logoId = 0;
        if (!logo.equals("")){
            m_logoId = ctx.getResources().getIdentifier(logo, "drawable", ctx.getPackageName());
        }
    }

    public int getNbTicket() {
        return m_nbTicket;
    }

    public int getOperatorId(){
        return m_operatorId;
    }

    /** Operator id exactly as stored at bit 9 (before any provider fallback). */
    public int getRawOperatorId() {
        return m_operatorIdRaw;
    }

    public boolean isSubscription() {
        return m_Subscription;
    }

    public Calendar getValidityDate() {
        return m_ValidityDate;
    }

    public int getLogoId() {
        return m_logoId;
    }

    public String getOperatorName() {
        return m_operatorName;
    }

    public void setProductCode(int code) {
        this.productCode = code;
    }

    public int getProductCode() {
        return productCode;
    }

    /**
     * Product map loaded once from {@code res/xml/product_codes.xml}.
     *
     * <p>G3/G4: this is the operator-aware map.  The real OPUS pairs are
     * scoped to the {@code ContractProvider} value (see
     * {@link #getProductOperatorId()}); the legacy two-bit
     * {@link #getOperatorId()} getter is intentionally left unchanged.
     */
    private static AtlasProductMap productMap = null;

    public static void loadProductCodes(Context ctx) {
        if (productMap != null) return;
        AtlasProductMap.Builder builder = new AtlasProductMap.Builder();
        try {
            XmlResourceParser xml = ctx.getResources().getXml(R.xml.product_codes);
            int event = xml.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = xml.getName();
                    if ("product".equals(tag)) {
                        String codeStr = xml.getAttributeValue(null, "code");
                        String name = xml.getAttributeValue(null, "name");
                        if (codeStr != null && name != null) {
                            builder.addProduct(parseProductCode(codeStr),
                                    parseOperatorId(xml.getAttributeValue(null, "operator")),
                                    name,
                                    xml.getAttributeValue(null, "source"));
                        }
                    } else if ("unmapped".equals(tag)) {
                        String codeStr = xml.getAttributeValue(null, "code");
                        if (codeStr != null) {
                            builder.addUnmapped(parseProductCode(codeStr),
                                    parseOperatorId(xml.getAttributeValue(null, "operator")),
                                    xml.getAttributeValue(null, "reason"));
                        }
                    }
                }
                event = xml.next();
            }
        } catch (Exception e) {
            Log.e(TAG, "Error loading product codes: " + e.getMessage());
        }
        // Optional official ARTM titles for the (zone, type, price) fallback.
        // Absent asset simply leaves the ARTM branch disabled.
        try {
            InputStream in = ctx.getAssets().open("artm_titres.json");
            try {
                builder.artm(AtlasArtmCatalog.parse(readUtf8(in)));
            } finally {
                in.close();
            }
        } catch (Exception ignored) {
            // No bundled catalog: product-code lookup still works.
        }
        productMap = builder.build();
    }

    private static String readUtf8(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) >= 0) out.write(buffer, 0, read);
        return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static int parseProductCode(String value) {
        try {
            return Integer.parseInt(value.trim(), 16);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static int parseOperatorId(String value) {
        if (value == null || value.trim().isEmpty()) return 0;
        try {
            String s = value.trim();
            if (s.startsWith("0x") || s.startsWith("0X")) {
                return Integer.parseInt(s.substring(2), 16);
            }
            return Integer.parseInt(s, 10);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** The loaded product map (may be null before {@link #loadProductCodes}). */
    public static AtlasProductMap getProductMap() {
        return productMap;
    }

    /** Test/tooling hook: install a map without an Android Context. */
    static void setProductMap(AtlasProductMap map) {
        productMap = map;
    }

    /**
     * Look up a product name using the operator-aware map, falling back to a
     * global entry.  Returns null when the code is not present.
     */
    public static String lookupProductName(int operatorId, int code) {
        if (productMap == null) return null;
        return productMap.lookup(operatorId, code).name;
    }

    /** True when the code exists for this operator (not just the global map). */
    public static boolean hasOperatorProduct(int operatorId, int code) {
        return productMap != null
                && productMap.lookup(operatorId, code).source
                == AtlasProductMap.Source.OPERATOR;
    }

    public static boolean hasGlobalProduct(int code) {
        return productMap != null
                && productMap.lookup(0, code).source == AtlasProductMap.Source.GLOBAL;
    }

    /**
     * Operator id used for the new product lookup.
     *
     * <p>For OPUS records this is the recovered
     * {@code AtlasContract.ContractProvider}; for MIFARE records (no Atlas
     * contract fields) it falls back to the page-5 operator id.  This does
     * not change the legacy {@link #getOperatorId()} (bit 9) getter.
     */
    public int getProductOperatorId() {
        if (m_AtlasFields != null && m_AtlasFields.provider != null) {
            return m_AtlasFields.provider;
        }
        return m_operatorId;
    }

    /** Full lookup result with source / raw code / raw operator. */
    public AtlasProductMap.Lookup getProductLookup() {
        int op = getProductOperatorId();
        int code = getProductLookupCode();
        if (productMap == null) {
            // Keep the view useful before loadProductCodes() is called.
            return new AtlasProductMap.Lookup(code, op, null,
                    AtlasProductMap.Source.UNKNOWN, "product map not loaded",
                    null, null, null, null, 0);
        }
        return productMap.lookup(op, code);
    }

    public String getProductName() {
        AtlasProductMap.Lookup lookup = getProductLookup();
        return lookup.name != null ? lookup.name
                : String.format("Unknown (code %04X)", getProductLookupCode());
    }

    public static String getProductName(int operatorId, int code) {
        String name = lookupProductName(operatorId, code);
        if (name != null) return name;
        return String.format("Unknown (code %04X)", code);
    }

    /** Human-readable provenance of the product-name lookup. */
    public String getProductNameSource() {
        return getProductLookup().source.label;
    }
}

