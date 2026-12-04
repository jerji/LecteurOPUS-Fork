package ang3l.opus.decoder;

import android.util.Log;
import android.util.Xml;

import org.xmlpull.v1.XmlSerializer;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;

import static ang3l.opus.decoder.Utils.bytesToHex;

/**
 * Created by etienned on 9/28/16.
 */
public class Mifare {


    public static final String TAG = "Mifare";

    private byte[][] m_Id;
    private byte[][] m_pagesData;
    private Card m_Card;



    /** Classic path: page 3 is the OTP ticket bitmap. */
    public Mifare(byte[][] cardData) {
        this(cardData, true);
    }

    /**
     * @param page3TicketBitmap false for NTAG (GET_VERSION byte 2 family
     *        {@code 0x04}), where page 3 is a Capability Container and must
     *        not be decoded as the OTP ticket bitmap.  The no-GET_VERSION
     *        classic path passes {@code true} and is unchanged (G15.10).
     */
    public Mifare(byte[][] cardData, boolean page3TicketBitmap){

        if (cardData == null) {
            throw new IllegalArgumentException("No Mifare data");
        }

        if (cardData.length == 4 && cardData[0] != null && cardData[0].length == 16) {
            // Legacy card dump: four 16-byte READ chunks (pages 0-3, 4-7, ...).
            m_pagesData = new byte[16][4];
            for (int i = 0; i < 4; i++) {
                m_pagesData[i + 0] = Arrays.copyOfRange(cardData[0], i * 4, 4 + i * 4);
                m_pagesData[i + 4] = Arrays.copyOfRange(cardData[1], i * 4, 4 + i * 4);
                m_pagesData[i + 8] = Arrays.copyOfRange(cardData[2], i * 4, 4 + i * 4);
                m_pagesData[i + 12] = Arrays.copyOfRange(cardData[3], i * 4, 4 + i * 4);
            }
        }
        else if (cardData.length >= 16 && cardData[0] != null && cardData[0].length == 4){
            // Already split into 4-byte pages.  A classic Ultralight has 16;
            // an Ultralight EV1/NTAG may expose up to 231.
            m_pagesData = cardData;
        }
        else {
            throw new IllegalArgumentException("Unsupported Mifare dump: "
                    + cardData.length + " chunks of "
                    + (cardData.length > 0 && cardData[0] != null ? cardData[0].length : 0)
                    + " bytes");
        }

        m_Id = new byte[2][4];
        m_Id[0] = m_pagesData[0];
        m_Id[1] = m_pagesData[1];

        m_Card = new Card();

        ArrayList<Contract> contractList = new ArrayList();
        Contract tempo = new Contract(m_pagesData[3], m_pagesData[4],
                m_pagesData[5], m_pagesData.length > 6 ? m_pagesData[6] : null,
                m_pagesData[10], page3TicketBitmap);
        contractList.add(tempo);

        ArrayList<Trip> tripList = new ArrayList();
        // Pages 6-7 are not a trip.  Pages 5-7 form the 96-bit Spirtech
        // FixedArea: mask(4) + NumeroProduit(14) + operator(8) + seller(6)
        // + DDV start(14) + DLU end(14) + unused(4) + certificate(32).
        // DDV/DLU are 1997-based day counts; on all 7 fixtures with a
        // non-zero DDV it is on/before the stored trips, and DLU (when set)
        // is after them (G15, projects/lecteur-opus/docs/MIFARE_UNKNOWNS.md).
        // TODO(G15): expose DDV/DLU once Contract/Card has a dedicated
        // validity field.  The 32-bit page-7 certificate is not a CRC.
        // The two real trip slots are pages 8-11 and 12-15.
        // Card.sortTrips() puts the decoded list in newest-first order.
        for (int start = 8; start <= 12 && start + 3 < m_pagesData.length; start += 4) {
            try {
                Trip tempoTrip = new Trip(m_pagesData[start],
                        m_pagesData[start + 1], m_pagesData[start + 3],
                        tempo.isSubscription());
                tripList.add(tempoTrip);
            } catch (IllegalArgumentException e) {
                Log.e(TAG, "Empty transit");
            }
        }
        m_Card = new Card(Card.CardType.OCCASIONNELLE, tripList, contractList, this.serialize());

        // Extract product code from page 5 bytes 0-1 (legacy collapsed 16-bit)
        int productCode = ((m_pagesData[5][0] & 0xFF) << 8) | (m_pagesData[5][1] & 0xFF);
        m_Card.setProductCode(productCode);
        // G15.18: keep the real 14-bit NumeroProduit and the full NXP UID
        // alongside the collapsed code.
        m_Card.setProductNumber14(AtlasFiles.mifareProductNumber14(m_pagesData[5]));
        m_Card.setUid(AtlasFiles.mifareUid(m_pagesData));
        m_Card.setUidBcc(AtlasFiles.mifareBcc0Valid(m_pagesData),
                AtlasFiles.mifareBcc1Valid(m_pagesData));
        Log.i(TAG, "Product code: " + String.format("%04X", productCode)
                + " (14-bit " + AtlasFiles.mifareProductNumber14(m_pagesData[5]) + ")");
    }

    public Card getCard(){
        return m_Card;
    }

    public String serialize(){

        try {
            XmlSerializer xmlSerializer = Xml.newSerializer();
            StringWriter writer = new StringWriter();

            xmlSerializer.setOutput(writer);

            //Start Document
            xmlSerializer.startDocument("UTF-8", true);
            //Open Tag <file>
            xmlSerializer.startTag("", "Mifare");

            xmlSerializer.startTag("", "Pages");
            for (int i = 0; i < m_pagesData.length; i++) {
                xmlSerializer.startTag("", "List");
                xmlSerializer.attribute("", "index", Integer.toString(i));
                xmlSerializer.text(bytesToHex(m_pagesData[i]));
                xmlSerializer.endTag("", "List");
            }
            xmlSerializer.endTag("", "Pages");
            xmlSerializer.endTag("", "Mifare");

            xmlSerializer.endDocument();

            return writer.toString();
        }
        catch (IOException e){
            Log.e("Mifare", "Error serialize");
            return "";
        }
    }
}
