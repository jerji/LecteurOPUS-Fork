package ang3l.opus.decoder;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertTrue;

/** Raw deep-scan extras must be present in the exported card JSON. */
public class CardRawExtrasTest {

    @Test
    public void rawDeepScanExtrasAreExported() {
        Card card = MifareTestData.card(
                MifareTestData.fixture("fixture-mifare-10-1trip.xml"));
        card.addExtraData("enum_2001", "FOUND EF 2001".getBytes(StandardCharsets.UTF_8));
        card.addExtraData("enum_2001_rec1", new byte[]{1, 2, 3});
        card.addExtraData("enum_sfi_07", "SFI 07 line".getBytes(StandardCharsets.UTF_8));
        card.addExtraData("f2001", new byte[]{4, 5});
        card.addExtraData("contract_2020_rec1", new byte[]{6});
        card.addExtraData("sfi_07_rec1", new byte[]{7});
        card.addExtraData("_fci_2001", new byte[]{8});
        card.addExtraData("_enum_summary", "summary".getBytes(StandardCharsets.UTF_8));

        String json = card.rawJson();
        assertTrue(json, json.contains("\"enum_2001\":\"FOUND EF 2001\""));
        assertTrue(json, json.contains("\"enum_2001_rec1\":\"010203\""));
        assertTrue(json, json.contains("\"enum_sfi_07\":\"SFI 07 line\""));
        assertTrue(json, json.contains("\"f2001\":\"0405\""));
        assertTrue(json, json.contains("\"contract_2020_rec1\":\"06\""));
        assertTrue(json, json.contains("\"sfi_07_rec1\":\"07\""));
        assertTrue(json, json.contains("\"fci_2001\":\"08\""));
        assertTrue(json, json.contains("\"enum_summary\":\"summary\""));
    }
}
