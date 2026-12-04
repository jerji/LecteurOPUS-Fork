package ang3l.opus.decoder;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertTrue;

/** Regression test for the Parcelable/Serializable crash on OPUS cards. */
public class CardSerializationTest {

    @Test
    public void cardWithAtlasTripAndContractIsSerializable() throws Exception {
        byte[] transit = new byte[32];
        transit[0] = 0x01;
        transit[1] = 0x23;
        transit[2] = 0x45;
        ArrayList<Trip> trips = new ArrayList<>();
        trips.add(new Trip(transit));

        byte[] subscription = new byte[32];
        byte[] ticket = new byte[32];
        ArrayList<Contract> contracts = new ArrayList<>();
        contracts.add(new Contract(subscription, ticket));

        Card card = new Card(Card.CardType.OPUS, trips, contracts, "");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new ObjectOutputStream(bytes).writeObject(card);
        assertTrue(bytes.size() > 0);
    }
}
