package ang3l.opus.decoder;

import android.util.Log;
import android.util.Xml;

import org.xmlpull.v1.XmlSerializer;

import java.io.IOException;
import java.io.Serializable;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

import static ang3l.opus.decoder.Utils.DateToStringNumber;
import static ang3l.opus.decoder.Utils.TimeToString;

/**
 * Created by etienned on 10/7/16.
 */
public class Card implements Serializable {

    public static final String TAG = "CARD";

    public enum SubscriptionType {
        DAY,
        WEEK,
        MONTH,
        TICKET,
    }

     public enum CardType {
            OPUS,
            OCCASIONNELLE,
     }

    private SubscriptionType m_Subscription; // Passe d'un jour, mois...
    private ArrayList<Trip> m_Trip;
    private ArrayList<Contract> m_Contract;
    private CardType m_Type;
    private Calendar m_ExpirationDate;
    private long m_ID;
    private String m_serializeRawCard;
    private int productCode;
    // G15.18: real 14-bit NumeroProduit and full NXP UID, kept alongside the
    // legacy collapsed 16-bit product code and the reduced card ID.
    private int m_ProductNumber14 = -1;
    private byte[] m_Uid;
    private boolean m_UidBcc0Valid;
    private boolean m_UidBcc1Valid;
    private HashMap<String, byte[]> m_ExtraData = new HashMap<>();

    public Map<String, byte[]> getExtraData() { return m_ExtraData; }
    public void addExtraData(String key, byte[] value) { m_ExtraData.put(key, value); }

    public Card(){
        // do nothing
    }

    public static Card fromRawSerialize(String rawXml) {
        if (rawXml == null || rawXml.isEmpty()) return null;
        try {
            java.io.ByteArrayInputStream bais = new java.io.ByteArrayInputStream(rawXml.getBytes("UTF-8"));
            javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            javax.xml.parsers.DocumentBuilder builder = factory.newDocumentBuilder();
            org.w3c.dom.Document doc = builder.parse(bais);

            if (rawXml.contains("<Mifare>")) {
                // MIFARE UL: parse pages from XML.  Classic Ultralight dumps
                // have 16 pages; EV1/NTAG dumps may have up to 231.
                org.w3c.dom.NodeList pages = doc.getElementsByTagName("List");
                int maxIndex = 15;
                for (int i = 0; i < pages.getLength(); i++) {
                    org.w3c.dom.Node idxNode = pages.item(i).getAttributes().getNamedItem("index");
                    if (idxNode == null) continue;
                    try {
                        int idx = Integer.parseInt(idxNode.getNodeValue());
                        if (idx > maxIndex) maxIndex = idx;
                    } catch (NumberFormatException ignored) {
                        // Skip malformed entries.
                    }
                }
                byte[][] pageData = new byte[maxIndex + 1][4];
                for (int i = 0; i < pageData.length; i++) pageData[i] = new byte[4];
                for (int i = 0; i < pages.getLength(); i++) {
                    org.w3c.dom.Node idxNode = pages.item(i).getAttributes().getNamedItem("index");
                    if (idxNode == null) continue;
                    String hex = pages.item(i).getTextContent().trim();
                    int idx = Integer.parseInt(idxNode.getNodeValue());
                    if (idx >= 0 && idx < pageData.length) {
                        pageData[idx] = hexStringToBytes(hex);
                    }
                }
                Mifare mifare = new Mifare(pageData);
                return mifare.getCard();
            } else if (rawXml.contains("<Opus>")) {
                // OPUS card: parse sections from XML
                org.w3c.dom.NodeList idNodes = doc.getElementsByTagName("ID");
                org.w3c.dom.NodeList expNodes = doc.getElementsByTagName("Expiration");
                org.w3c.dom.NodeList transitNodes = doc.getElementsByTagName("Transit");
                org.w3c.dom.NodeList subNodes = doc.getElementsByTagName("Subscription");
                org.w3c.dom.NodeList ticketNodes = doc.getElementsByTagName("Ticket");

                byte[] dataID = hexStringToBytes(idNodes.item(0).getTextContent().trim());
                byte[] dataExp = hexStringToBytes(expNodes.item(0).getTextContent().trim());

                // Parse transit entries
                byte[][] dataTransit = new byte[3][];
                if (transitNodes.getLength() > 0) {
                    org.w3c.dom.NodeList transitList = transitNodes.item(0).getChildNodes();
                    int idx = 0;
                    for (int i = 0; i < transitList.getLength() && idx < 3; i++) {
                        if (transitList.item(i).getNodeName().equals("List")) {
                            dataTransit[idx++] = hexStringToBytes(
                                transitList.item(i).getTextContent().trim());
                        }
                    }
                }

                // Parse subscription entries
                byte[][] dataSubscription = new byte[4][];
                if (subNodes.getLength() > 0) {
                    org.w3c.dom.NodeList subList = subNodes.item(0).getChildNodes();
                    int idx = 0;
                    for (int i = 0; i < subList.getLength() && idx < 4; i++) {
                        if (subList.item(i).getNodeName().equals("List")) {
                            dataSubscription[idx++] = hexStringToBytes(
                                subList.item(i).getTextContent().trim());
                        }
                    }
                }

                // Parse ticket entries
                byte[][] dataTicket = new byte[4][];
                if (ticketNodes.getLength() > 0) {
                    org.w3c.dom.NodeList ticketList = ticketNodes.item(0).getChildNodes();
                    int idx = 0;
                    for (int i = 0; i < ticketList.getLength() && idx < 4; i++) {
                        if (ticketList.item(i).getNodeName().equals("List")) {
                            dataTicket[idx++] = hexStringToBytes(
                                ticketList.item(i).getTextContent().trim());
                        }
                    }
                }

                Opus opus = new Opus(dataID, dataExp, dataTransit, dataSubscription, dataTicket);
                return opus.getCard();
            }
        } catch (Exception e) {
            Log.e(TAG, "fromRawSerialize error: " + e.getMessage());
        }
        return null;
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

    public Card(CardType p_Type, long p_ID, Calendar p_ExpirationDate,
                ArrayList<Trip> p_Trip,  ArrayList<Contract> p_Contract, String serialize) {
        m_Type = p_Type;
        m_ID = p_ID;
        m_ExpirationDate = p_ExpirationDate;
        m_Trip = sortTrips(p_Trip);
        m_Contract = p_Contract;
        m_serializeRawCard = serialize;
    }

    public Card(CardType p_Type, ArrayList<Trip> p_Trip, ArrayList<Contract> p_Contract, String serialize) {
        m_Type = p_Type;
        m_Contract = p_Contract;
        m_Trip = sortTrips(p_Trip);
        m_serializeRawCard = serialize;
    }


    public ArrayList<Trip> getTrip(){
        return m_Trip;
    }

    public ArrayList<Contract> getContract(){
        return m_Contract;
    }

    public void setSubscription(SubscriptionType p_Subscription){
        m_Subscription = p_Subscription;
    }

    public ArrayList<Trip> sortTrips(ArrayList<Trip> p_Trip){
        // Sorting

        Collections.sort(p_Trip, new Comparator<Trip>() {
            @Override
            public int compare(Trip trip2, Trip trip1)
            {

                return  trip1.getDateTime().compareTo(trip2.getDateTime());
            }
        });
        return p_Trip;
    }
    public void setExpirationDate(Calendar p_ExpirationDate){
        m_ExpirationDate = p_ExpirationDate;
    }
    public void setType(CardType p_Type){
        m_Type = p_Type;
    }
    public Calendar getExpirationDate(){
        return m_ExpirationDate;
    }

    public CardType getType(){
        return m_Type;
    }
    public long getID() {
        return m_ID;
    }
    public void setID(long p_ID){
        m_ID = p_ID;
    }

    public String getRawSerialize(){
        // This return the raw data in xml form
        return m_serializeRawCard;
    }

    public void setProductCode(int code) {
        this.productCode = code;
    }

    public int getProductCode() {
        return productCode;
    }

    /** Real 14-bit MIFARE {@code NumeroProduit}; -1 when not applicable. */
    public int getProductNumber14() {
        return m_ProductNumber14;
    }

    public void setProductNumber14(int productNumber14) {
        m_ProductNumber14 = productNumber14;
    }

    /** Full NXP UID (7 bytes for the observed cards), or null. */
    public byte[] getUid() {
        return m_Uid;
    }

    public void setUid(byte[] uid) {
        m_Uid = uid;
    }

    public boolean isUidBcc0Valid() { return m_UidBcc0Valid; }
    public boolean isUidBcc1Valid() { return m_UidBcc1Valid; }

    public void setUidBcc(boolean bcc0Valid, boolean bcc1Valid) {
        m_UidBcc0Valid = bcc0Valid;
        m_UidBcc1Valid = bcc1Valid;
    }

    public String rawJson() {
        StringBuilder json = new StringBuilder();
        json.append("{");
        json.append("\"cardKind\":\"PHYSICAL\"");
        json.append(",\"physicalCard\":true");
        json.append(",\"medium\":\"physical OPUS/MIFARE card\"");
        json.append(",\"type\":\"").append(m_Type.name()).append("\"");
        json.append(",\"id\":").append(m_ID);
        if (m_ExpirationDate != null) {
            json.append(",\"expirationDate\":\"").append(DateToStringNumber(m_ExpirationDate)).append("\"");
        }
        json.append(",\"productCode\":\"").append(String.format("%04X", productCode)).append("\"");
        // G15.18: legacy collapsed 16-bit code stays visible; the real
        // 14-bit number and full NXP UID are additive fields.
        if (m_ProductNumber14 >= 0) {
            json.append(",\"productNumber14\":").append(m_ProductNumber14);
            json.append(",\"productNumberHex\":\"")
                    .append(String.format("%04X", m_ProductNumber14)).append("\"");
        }
        if (m_Uid != null && m_Uid.length > 0) {
            json.append(",\"uid\":\"").append(uidColonHex(m_Uid)).append("\"");
            json.append(",\"uidHex\":\"").append(AtlasCatalog.hex(m_Uid)).append("\"");
            json.append(",\"uidByteCount\":").append(m_Uid.length);
            json.append(",\"uidBcc0Valid\":").append(m_UidBcc0Valid);
            json.append(",\"uidBcc1Valid\":").append(m_UidBcc1Valid);
        }
        // Trips
        json.append(",\"trips\":[");
        for (int i = 0; i < m_Trip.size(); i++) {
            if (i > 0) json.append(",");
            Trip trip = m_Trip.get(i);
            json.append("{");
            json.append("\"index\":").append(i);
            if (trip.getDateTime() != null) {
                json.append(",\"date\":\"").append(DateToStringNumber(trip.getDateTime())).append("\"");
                json.append(",\"time\":\"").append(TimeToString(trip.getDateTime())).append("\"");
            }
            json.append(",\"transfer\":").append(trip.getTransfer());
            json.append(",\"operatorId\":").append(trip.getOperatorId());
            json.append(",\"busId\":").append(trip.getBusId());
            if (trip.getOperatorName() != null)
                json.append(",\"operatorName\":\"").append(trip.getOperatorName()).append("\"");
            if (trip.getBusName() != null)
                json.append(",\"busName\":\"").append(trip.getBusName()).append("\"");
            json.append("}");
        }
        json.append("]");
        // Contracts
        json.append(",\"contracts\":[");
        for (int i = 0; i < m_Contract.size(); i++) {
            if (i > 0) json.append(",");
            Contract contract = m_Contract.get(i);
            json.append("{");
            json.append("\"index\":").append(i);
            json.append(",\"subscription\":").append(contract.isSubscription());
            json.append(",\"valid\":").append(contract.isValid());
            json.append(",\"nbTicket\":").append(contract.getNbTicket());
            // G18: operatorId is the resolved lookup operator (Atlas
            // ContractProvider for OPUS, FixedArea issuer/network for
            // MIFARE).  The legacy bit-9/page-5 value stays explicit.
            json.append(",\"operatorId\":").append(contract.getProductOperatorId());
            json.append(",\"legacyOperatorId\":").append(contract.getOperatorId());
            json.append(",\"operatorRaw\":").append(contract.getRawOperatorId());
            if (contract.getOperatorRole() != null)
                json.append(",\"operatorRole\":\"")
                        .append(escapeJson(contract.getOperatorRole())).append("\"");
            if (contract.getOperatorName() != null)
                json.append(",\"operatorName\":\"").append(contract.getOperatorName()).append("\"");
            json.append(",\"contractProvider\":").append(contract.getContractProvider());
            if (contract.getValidityDate() != null)
                json.append(",\"validityDate\":\"").append(DateToStringNumber(contract.getValidityDate())).append("\"");
            if (contract.getValidityStart() != null)
                json.append(",\"validityStart\":\"").append(DateToStringNumber(contract.getValidityStart())).append("\"");
            if (contract.getValidityEnd() != null)
                json.append(",\"validityEnd\":\"").append(DateToStringNumber(contract.getValidityEnd())).append("\"");
            // G15.17: FixedArea DDV/DLU (MIFARE) are additive; OPUS records
            // leave them at -1/null.
            if (contract.getDdvDays() >= 0) {
                json.append(",\"ddvDays\":").append(contract.getDdvDays());
                if (contract.getDdv() != null)
                    json.append(",\"ddvDate\":\"")
                            .append(DateToStringNumber(contract.getDdv())).append("\"");
            }
            if (contract.getDluDays() >= 0) {
                json.append(",\"dluDays\":").append(contract.getDluDays());
                if (contract.getDlu() != null)
                    json.append(",\"dluDate\":\"")
                            .append(DateToStringNumber(contract.getDlu())).append("\"");
            }
            if (contract.getProductNumber14() >= 0)
                json.append(",\"productNumber14\":").append(contract.getProductNumber14());
            json.append(",\"page3TicketBitmapDecoded\":")
                    .append(contract.isPage3TicketBitmapDecoded());
            if (contract.isPage3CapabilityContainer())
                json.append(",\"page3Role\":\"NTAG Capability Container (ticket bitmap not decoded)\"");
            json.append(",\"productCode\":\"").append(String.format("%04X", contract.getProductCode())).append("\"");
            json.append(",\"productName\":\"").append(escapeJson(contract.getProductName())).append("\"");
            AtlasProductMap.Lookup productLookup = contract.getProductLookup();
            json.append(",\"productLookup\":\"").append(productLookup.source.label).append("\"");
            json.append(",\"lookupOperatorId\":").append(contract.getProductOperatorId());
            json.append(",\"lookupOperatorName\":")
                    .append(productLookup.operatorName() == null ? "null"
                            : "\"" + escapeJson(productLookup.operatorName()) + "\"");
            json.append(",\"rawProductOperator\":").append(contract.getOperatorId());
            json.append(",\"rawProductCode\":\"").append(productLookup.codeHex()).append("\"");
            if (productLookup.detail != null)
                json.append(",\"productLookupDetail\":\"")
                        .append(escapeJson(productLookup.detail)).append("\"");
            if (productLookup.artmTitreId != null)
                json.append(",\"artmTitreId\":").append(productLookup.artmTitreId);
            json.append(",\"contractTariff\":\"").append(String.format("%04X", contract.getContractTariff())).append("\"");
            json.append(",\"contractGeneralBitmap\":").append(contract.getContractGeneralBitmap());
            json.append(",\"validityBitmap\":").append(contract.getValidityBitmap());
            json.append(",\"usedCounter\":").append(contract.getUsedCounter());
            json.append(",\"useLimit\":").append(contract.getUseLimit());
            json.append(",\"score\":").append(contract.getScore());
            json.append(",\"contractContext\":").append(contract.getContractContext());
            json.append("}");
        }
        json.append("]");
        // G3/G4: compact product lookup report (source + raw code/operator).
        json.append(",\"product_lookup_report\":").append(productLookupReportJson());
        // ATLAS diagnostic extras (raw bytes; exported for offline analysis).
        json.append(",\"atlas\":{");
        boolean firstExtra = true;
        String[] atlasKeys = {"_uid", "_icc", "_aid", "_atr_hist", "_ats_hi",
                "_sv_get", "_sv_get_sw", "_sv_get_mode", "_sv_get_raw",
                "_apdu_log", "_card_tech", "_tech", "_tag_description", "_read_rule_read",
                "_environment", "_bcl", "_enum_summary", "_enum_report",
                "_enum_files", "_enum_mode", "_enum_discovery", "_enum_probes",
                "_found_files", "_version", "_page3_ticket_bitmap"};
        for (String key : atlasKeys) {
            byte[] value = m_ExtraData.get(key);
            if (value == null) continue;
            if (!firstExtra) json.append(",");
            firstExtra = false;
            String field = key.substring(1); // drop leading underscore
            boolean text = "_sv_get_sw".equals(key) || "_sv_get_mode".equals(key)
                    || "_apdu_log".equals(key)
                    || "_card_tech".equals(key) || "_tech".equals(key)
                    || "_tag_description".equals(key) || "_read_rule_read".equals(key)
                    || "_enum_summary".equals(key) || "_enum_report".equals(key)
                    || "_enum_files".equals(key)
                    || "_enum_mode".equals(key) || "_enum_discovery".equals(key)
                    || "_enum_probes".equals(key) || "_found_files".equals(key)
                    || "_page3_ticket_bitmap".equals(key);
            if (text) {
                json.append("\"").append(field).append("\":\"")
                        .append(escapeJson(new String(value,
                                java.nio.charset.StandardCharsets.UTF_8)))
                        .append("\"");
            } else {
                json.append("\"").append(field).append("\":\"")
                        .append(AtlasCatalog.hex(value)).append("\"");
            }
        }
        // Raw per-file records and FCI bytes are not in the fixed list above;
        // export them too so deep-scan data survives export/import.
        java.util.List<String> rawKeys = new java.util.ArrayList<>();
        for (String key : m_ExtraData.keySet()) {
            if (AtlasRawKeys.isRawKey(key) && !isInAtlasKeys(key, atlasKeys)) {
                rawKeys.add(key);
            }
        }
        java.util.Collections.sort(rawKeys);
        for (String key : rawKeys) {
            byte[] value = m_ExtraData.get(key);
            if (value == null) continue;
            if (!firstExtra) json.append(",");
            firstExtra = false;
            String field = key.startsWith("_") ? key.substring(1) : key;
            if (AtlasRawKeys.isTextKey(key)) {
                json.append("\"").append(field).append("\":\"")
                        .append(escapeJson(new String(value,
                                java.nio.charset.StandardCharsets.UTF_8)))
                        .append("\"");
            } else {
                json.append("\"").append(field).append("\":\"")
                        .append(AtlasCatalog.hex(value)).append("\"");
            }
        }
        json.append("}");
        // Include raw XML for full round-trip import
        if (m_serializeRawCard != null) {
            json.append(",\"rawXml\":\"")
                .append(m_serializeRawCard.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n"))
                .append("\"");
        }
        json.append("}");
        return json.toString();
    }

    private static boolean isInAtlasKeys(String key, String[] atlasKeys) {
        for (String candidate : atlasKeys) {
            if (candidate.equals(key)) return true;
        }
        return false;
    }

    private String productLookupReportJson() {
        StringBuilder j = new StringBuilder();
        AtlasProductMap map = Contract.getProductMap();
        j.append("{");
        j.append("\"mapLoaded\":").append(map != null);
        if (map != null) {
            j.append(",\"mappedEntries\":").append(map.mappedCount());
            j.append(",\"operatorEntries\":").append(map.operatorEntryCount());
            j.append(",\"globalEntries\":").append(map.globalEntryCount());
            j.append(",\"unmappedEntries\":").append(map.unmappedCount());
            j.append(",\"artmLoaded\":").append(map.hasArtm());
            j.append(",\"artmTitles\":")
                    .append(map.artmCatalog() == null ? 0 : map.artmCatalog().size());
        }
        j.append(",\"contracts\":[");
        if (m_Contract != null) {
            for (int i = 0; i < m_Contract.size(); i++) {
                if (i > 0) j.append(",");
                Contract c = m_Contract.get(i);
                AtlasProductMap.Lookup lookup = c.getProductLookup();
                j.append("{");
                j.append("\"index\":").append(i);
                j.append(",\"operatorId\":").append(lookup.operatorId);
                j.append(",\"rawOperator\":").append(c.getOperatorId());
                j.append(",\"legacyOperatorId\":").append(c.getOperatorId());
                if (c.getOperatorRole() != null) {
                    j.append(",\"operatorRole\":\"")
                            .append(escapeJson(c.getOperatorRole())).append("\"");
                }
                j.append(",\"rawCode\":\"").append(lookup.codeHex()).append("\"");
                j.append(",\"source\":\"").append(lookup.source.label).append("\"");
                j.append(",\"name\":")
                        .append(lookup.name == null ? "null"
                                : "\"" + escapeJson(lookup.name) + "\"");
                if (lookup.detail != null) {
                    j.append(",\"detail\":\"").append(escapeJson(lookup.detail)).append("\"");
                }
                if (lookup.artmTitreId != null) {
                    j.append(",\"artmTitreId\":").append(lookup.artmTitreId);
                }
                j.append("}");
            }
        }
        j.append("]}");
        return j.toString();
    }

    private static String uidColonHex(byte[] uid) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < uid.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format("%02X", uid[i] & 0xFF));
        }
        return sb.toString();
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    public String serialize() {
        // This return the data in xml form

        try {
            XmlSerializer xmlSerializer = Xml.newSerializer();
            StringWriter writer = new StringWriter();

            xmlSerializer.setOutput(writer);

            //Start Document
            xmlSerializer.startDocument("UTF-8", true);
            //Open Tag <file>
            xmlSerializer.startTag("", "Card");

            xmlSerializer.startTag("", "Type");
            xmlSerializer.text(m_Type.name());
            xmlSerializer.endTag("", "Type");

            xmlSerializer.startTag("", "ID");
            xmlSerializer.text(Long.toString(m_ID));
            xmlSerializer.endTag("", "ID");

            if (m_ExpirationDate != null) {
                xmlSerializer.startTag("", "ExpirationDate");
                xmlSerializer.text(DateToStringNumber(m_ExpirationDate));
                xmlSerializer.endTag("", "ExpirationDate");
            }

            xmlSerializer.startTag("", "Trip");
            for (int i = 0; i < m_Trip.size(); i++) {
                Trip trip = m_Trip.get(i);
                xmlSerializer.startTag("", "List");
                xmlSerializer.attribute("", "index", Integer.toString(i));

                if (trip.getDateTime() != null) {
                    xmlSerializer.attribute("", "Date", DateToStringNumber(trip.getDateTime()));
                    xmlSerializer.attribute("", "Time", TimeToString(trip.getDateTime()));
                }
                xmlSerializer.attribute("", "Transfert", Boolean.toString(trip.getTransfer()));
                xmlSerializer.attribute("", "OperatorId", Integer.toString(trip.getOperatorId()));
                xmlSerializer.attribute("", "BusId", Integer.toString(trip.getBusId()));
                if (trip.getOperatorName() != null)
                    xmlSerializer.attribute("", "OperatorName", trip.getOperatorName());
                if (trip.getBusName() != null)
                    xmlSerializer.attribute("", "BusName", trip.getBusName());

                xmlSerializer.endTag("", "List");
            }
            xmlSerializer.endTag("", "Trip");

            xmlSerializer.startTag("", "Contract");
            for (int i = 0; i < m_Contract.size(); i++) {
                Contract contract = m_Contract.get(i);
                xmlSerializer.startTag("", "List");
                xmlSerializer.attribute("", "index", Integer.toString(i));

                xmlSerializer.attribute("", "Subscription", Boolean.toString(contract.isSubscription()));
                xmlSerializer.attribute("", "Valid", Boolean.toString(contract.isValid()));
                xmlSerializer.attribute("", "NbTicket", Integer.toString(contract.getNbTicket()));
                xmlSerializer.attribute("", "OperatorId", Integer.toString(contract.getOperatorId()));
                if (contract.getOperatorName() != null)
                    xmlSerializer.attribute("", "OperatorName", contract.getOperatorName());
                if (contract.getValidityDate() != null)
                    xmlSerializer.attribute("", "ValidityDate", DateToStringNumber(contract.getValidityDate()));

                xmlSerializer.endTag("", "List");
            }
            xmlSerializer.endTag("", "Contract");

            xmlSerializer.endTag("", "Card");
            xmlSerializer.endDocument();

            return writer.toString();
        }
        catch (IOException e){
            Log.e(TAG, "Error serialize");
            return "";
        }
    }
}