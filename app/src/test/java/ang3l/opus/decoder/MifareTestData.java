package ang3l.opus.decoder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Host-test helper for the MIFARE fixtures.
 *
 * <p>{@link Mifare} itself logs through {@code android.util.Log} and
 * serialises through {@code android.util.Xml}, which are not available in a
 * plain JVM unit test.  This helper performs the same page-to-Card decode as
 * {@link Mifare} using only the pure decoders, so the fixture XML can still be
 * exercised on the host.
 */
final class MifareTestData {

    private static final Pattern PAGE =
            Pattern.compile("<List index=\"(\\d+)\">([0-9A-Fa-f]+)</List>");

    private MifareTestData() {
    }

    static byte[][] fixture(String fileName) {
        InputStream in = MifareTestData.class.getResourceAsStream("/cards/" + fileName);
        if (in == null) {
            throw new AssertionError("test resource /cards/" + fileName + " not found");
        }
        String xml;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) out.write(buffer, 0, read);
            xml = new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError("cannot read /cards/" + fileName, e);
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // Nothing useful to do in a test helper.
            }
        }
        return parsePages(xml);
    }

    static byte[][] parsePages(String xml) {
        Matcher matcher = PAGE.matcher(xml);
        int maxIndex = 15;
        ArrayList<Integer> indexes = new ArrayList<>();
        ArrayList<byte[]> values = new ArrayList<>();
        while (matcher.find()) {
            int index = Integer.parseInt(matcher.group(1));
            indexes.add(index);
            values.add(hex(matcher.group(2)));
            if (index > maxIndex) maxIndex = index;
        }
        if (indexes.isEmpty()) {
            throw new AssertionError("no <List index=...> pages in fixture");
        }
        byte[][] pages = new byte[maxIndex + 1][4];
        for (int i = 0; i < pages.length; i++) pages[i] = new byte[4];
        for (int i = 0; i < indexes.size(); i++) {
            byte[] value = values.get(i);
            if (value.length != 4) {
                throw new AssertionError("page " + indexes.get(i) + " is "
                        + value.length + " bytes, expected 4");
            }
            pages[indexes.get(i)] = value;
        }
        return pages;
    }

    static byte[][] blankPages() {
        byte[][] pages = new byte[16][4];
        for (int i = 0; i < pages.length; i++) pages[i] = new byte[4];
        return pages;
    }

    static byte[][] copy(byte[][] pages) {
        byte[][] out = new byte[pages.length][];
        for (int i = 0; i < pages.length; i++) {
            out[i] = pages[i] == null ? new byte[4] : pages[i].clone();
        }
        return out;
    }

    static Contract contract(byte[][] pages) {
        return contract(pages, true);
    }

    static Contract contract(byte[][] pages, boolean page3TicketBitmap) {
        return new Contract(pages[3], pages[4], pages[5],
                pages.length > 6 ? pages[6] : null, pages[10],
                page3TicketBitmap);
    }

    static Card card(byte[][] pages) {
        return card(pages, true);
    }

    static Card card(byte[][] pages, boolean page3TicketBitmap) {
        Contract contract = contract(pages, page3TicketBitmap);
        ArrayList<Contract> contracts = new ArrayList<>();
        contracts.add(contract);

        ArrayList<Trip> trips = new ArrayList<>();
        for (int start = 8; start <= 12 && start + 3 < pages.length; start += 4) {
            try {
                trips.add(new Trip(pages[start], pages[start + 1],
                        pages[start + 3], contract.isSubscription()));
            } catch (IllegalArgumentException ignored) {
                // Empty trip slot: the app logs and skips it.
            }
        }

        Card card = new Card(Card.CardType.OCCASIONNELLE, trips, contracts, "");
        card.setProductCode(((pages[5][0] & 0xFF) << 8) | (pages[5][1] & 0xFF));
        card.setProductNumber14(AtlasFiles.mifareProductNumber14(pages[5]));
        card.setUid(AtlasFiles.mifareUid(pages));
        card.setUidBcc(AtlasFiles.mifareBcc0Valid(pages),
                AtlasFiles.mifareBcc1Valid(pages));
        return card;
    }

    static byte[] hex(String value) {
        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static String hex(byte[] value) {
        StringBuilder sb = new StringBuilder(value.length * 2);
        for (byte b : value) {
            sb.append(String.format(java.util.Locale.US, "%02X", b & 0xFF));
        }
        return sb.toString();
    }
}
