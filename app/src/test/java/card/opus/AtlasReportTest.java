package card.opus;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Checks the merged Card Data report sections used by the UI. */
public class AtlasReportTest {

    @Test
    public void sectionsAreNamedAndNotEmpty() {
        Card card = new Card(Card.CardType.OPUS,
                new ArrayList<>(), new ArrayList<>(), "");
        List<AtlasReport.Section> sections = AtlasReport.sections(card);
        assertTrue(sections.size() >= 3);

        Set<String> titles = new HashSet<>();
        for (AtlasReport.Section section : sections) {
            assertTrue("empty section " + section.title, !section.body.trim().isEmpty());
            assertTrue("duplicate section " + section.title, titles.add(section.title));
        }
        assertTrue(titles.contains("Overview"));
        assertTrue(titles.contains("Diagnostics & unknowns"));
        assertFalse(titles.contains("MIFARE pages & fields"));
    }

    @Test
    public void mifareCardGetsItsOwnPageSection() {
        String rawXml = "<Mifare><Pages>"
                + page(0, "11223344") + page(1, "55667788") + page(2, "99AABBCC")
                + page(3, "00000001") + page(4, "00000000") + page(5, "32940120")
                + page(6, "00000000") + page(7, "00000000") + page(8, "00000000")
                + page(9, "00000000") + page(10, "00000000") + page(11, "00000000")
                + page(12, "00000000") + page(13, "00000000") + page(14, "00000000")
                + page(15, "00000000")
                + "</Pages></Mifare>";
        Card card = new Card(Card.CardType.OCCASIONNELLE,
                new ArrayList<>(), new ArrayList<>(), rawXml);

        Set<String> titles = new HashSet<>();
        for (AtlasReport.Section section : AtlasReport.sections(card)) {
            titles.add(section.title);
        }
        assertTrue(titles.contains("MIFARE pages & fields"));

        String full = AtlasReport.fullReport(card);
        assertTrue(full.contains("ATLAS decoded view"));
        assertTrue(full.contains("MIFARE pages & fields"));
        assertFalse(full.contains("HCE virtual card: NO"));
    }

    private static String page(int index, String hex) {
        return "<List index=\"" + index + "\">" + hex + "</List>";
    }
}
