package ang3l.opus.decoder;

import android.content.Context;
import android.content.res.XmlResourceParser;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Calendar;

/**
 * Created by etienned on 10/6/16.
 */


public class Trip implements Serializable {

    public static final String TAG = "Trip";
    private Calendar m_DateTime;
    private boolean m_Transfer;
    private int m_operatorId;
    private int m_busId;
    private String m_busName;
    private String m_operatorName;
    private int m_logoId;

    // Recovered OPUS event fields, kept for the ATLAS diagnostic view.
    private AtlasTrip.Opus m_AtlasTrip;

    public Trip(byte[] page0, byte[] page1, byte[] page2, boolean subscription) throws IllegalArgumentException { // Constructor transit for Mifare

        if (page0 == null || page1 == null ||
            Arrays.equals(page0, Utils.HexStringToByteArray("00000000"))
                || Arrays.equals(page1, Utils.HexStringToByteArray("00000000"))) {
            throw new IllegalArgumentException("Empty Trip");
        } else {
            int days = Utils.bytesToInt(page0, 6, 14);
            int mins0 = Utils.bytesToInt(page0, 20, 11);
            int mins1 = Utils.bytesToInt(page1, 0, 11);

            // G15: page 11/15 bits 0-6 are the validation context:
            //   0x10 = normal validation, 0x11 = correspondence/transfer,
            //   0x00 = subscription validation.
            // On all 37 non-empty slots of the 19 fixtures this agrees with
            // the expected transfer flag (and, for non-subscription cards,
            // with mins0 != mins1).  Prefer the explicit field and keep the
            // old minute comparison as a fallback for unknown contexts.
            int context = page2 != null ? Utils.bytesToInt(page2, 0, 7) : -1;
            if (subscription) {
                // The contract flag is authoritative: subscription cards must
                // never be shown as transfers.
                m_Transfer = false;
            } else if (context == 0x10) {
                m_Transfer = false;
            } else if (context == 0x11) {
                m_Transfer = true;
            } else {
                m_Transfer = mins0 != mins1;
            }
            m_DateTime = Utils.intToDateTime(days, mins1);

            // Bus number
            m_busId = Utils.bytesToInt(page1, 11, 9);
            // Operator ID - handle null/zero page2 gracefully
            if (page2 != null) {
                m_operatorId = Utils.bytesToInt(page2, 7, 8);
            } else {
                m_operatorId = 0;
            }
        }
    }

    public Trip(byte[] transitData) throws IllegalArgumentException { // Constructor transit for Opus
        AtlasTrip.Opus event = AtlasTrip.decodeOpus(transitData);
        if (event.empty || (event.error != null && event.routeNumber == null
                && event.dateDays == 0 && event.timeMinutes == 0)) {
            throw new IllegalArgumentException("Empty Trip");
        }
        m_AtlasTrip = event;
        m_DateTime = Utils.intToDateTime(event.dateDays, event.timeMinutes);
        m_busId = event.routeNumberValue();
        m_operatorId = event.legacyOperatorId();
        m_Transfer = event.isTransferCandidate();
    }

    /** Recovered OPUS event fields (null for a Mifare trip). */
    public AtlasTrip.Opus getAtlasTrip() {
        return m_AtlasTrip;
    }

    public int getServiceProvider() {
        return m_AtlasTrip == null || m_AtlasTrip.serviceProvider == null
                ? 0 : m_AtlasTrip.serviceProvider;
    }

    public int getRouteNumber() {
        return m_AtlasTrip == null ? m_busId : m_AtlasTrip.routeNumberValue();
    }

    public int getContractPointer() {
        return m_AtlasTrip == null || m_AtlasTrip.contractPointer == null
                ? -1 : m_AtlasTrip.contractPointer;
    }

    public int getEventCodeCandidate() {
        return m_AtlasTrip == null || m_AtlasTrip.eventCodeCandidate() == null
                ? -1 : m_AtlasTrip.eventCodeCandidate();
    }

    public int getValidationResultCandidate() {
        return m_AtlasTrip == null || m_AtlasTrip.validationResultCandidate() == null
                ? -1 : m_AtlasTrip.validationResultCandidate();
    }

    /** The OPUS event layout has no fare field; returns -1 when absent. */
    public int getFareAmount() {
        return m_AtlasTrip == null || m_AtlasTrip.fareAmountCandidate() == null
                ? -1 : m_AtlasTrip.fareAmountCandidate();
    }

    public Calendar getFirstStampDateTime() {
        if (m_AtlasTrip == null || m_AtlasTrip.firstStampDays == null
                || m_AtlasTrip.firstStampMinutes == null) {
            return null;
        }
        return Utils.intToDateTime(m_AtlasTrip.firstStampDays,
                m_AtlasTrip.firstStampMinutes);
    }

    public String getRawHex() {
        return m_AtlasTrip == null ? null : m_AtlasTrip.rawHex();
    }

    public Calendar getDateTime(){
        return m_DateTime;
    }

    public int getBusId(){
        return m_busId;
    }

    public int getOperatorId(){
        return m_operatorId;
    }

    public String getTripId(){
        String date = Utils.DateToStringNumber(m_DateTime);
        String time = Utils.TimeToString(m_DateTime);
        return Utils.md5(date+time);
    }

    public boolean getTransfer() {
        return m_Transfer;
    }

    public int getLogoId(){ return m_logoId;}

    public String getBusName(){ return m_busName;}

    public String getOperatorName(){ return m_operatorName;}

    public void setBusFromXml(Context ctx){
        String node = "";
        String busFile = "";
        String logo = "";
        m_busName = "";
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
                            String operatorId = operatorXml.getAttributeValue(null, "id");
                            if (operatorId != null && operatorId.equals("" + m_operatorId)) {
                                String operatorLogo = operatorXml.getAttributeValue(null, "logo");
                                String operatorFile = operatorXml.getAttributeValue(null, "file");
                                if (operatorLogo != null) logo = operatorLogo;
                                if (operatorFile != null) busFile = operatorFile;
                                String operatorName = operatorXml.getAttributeValue(null, "name");
                                if (operatorName != null) m_operatorName = operatorName;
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

        // Find bus in XML file
        if (!busFile.isEmpty()) {
            int xmlId = ctx.getResources().getIdentifier(busFile, "xml", ctx.getPackageName());
            if (xmlId != 0) {
                try {
                    XmlResourceParser busXml = ctx.getResources().getXml(xmlId);
                    int event = busXml.getEventType();
                    outerloop:
                    while (event != XmlPullParser.END_DOCUMENT) {
                        switch (event) {
                            case XmlPullParser.START_TAG:
                                node = busXml.getName();
                                if (node.equals("bus")) {
                                    String busId = busXml.getAttributeValue(null, "id");
                                    if (busId != null && busId.equals("" + m_busId)) {
                                        String busName = busXml.getAttributeValue(null, "name");
                                        if (busName != null) m_busName = busName;
                                        // Not every operator file has a per-bus
                                        // logo (rtl.xml does not); keep the
                                        // operator logo in that case.
                                        String busLogo = busXml.getAttributeValue(null, "logo");
                                        logo = pickLogo(logo, busLogo);
                                        break outerloop;
                                    }
                                }
                                break;
                        }
                        event = busXml.next();
                    }
                } catch (Exception e) {
                    Log.e("CardActivity", "Error parsing stations XML file: " + e.getMessage());
                }
            }
        }
        m_logoId = R.mipmap.bus_logo;
        if (logo != null && !logo.isEmpty()) {
            int logoId = ctx.getResources().getIdentifier(logo, "drawable", ctx.getPackageName());
            if (logoId != 0) m_logoId = logoId;
        }
    }

    /**
     * Pick the per-bus logo when the operator file defines one, otherwise keep
     * the operator logo.  Some files (notably {@code rtl.xml}) have no
     * per-bus {@code logo} attribute; assigning the null attribute directly
     * used to crash the card screen on RTL trips.
     */
    static String pickLogo(String operatorLogo, String busLogo) {
        return busLogo != null && !busLogo.isEmpty() ? busLogo : operatorLogo;
    }
}
