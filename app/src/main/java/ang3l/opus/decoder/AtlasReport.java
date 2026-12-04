package ang3l.opus.decoder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the decoded ATLAS report for a physical OPUS or MIFARE card.
 *
 * <p>The report is split into named sections so the UI can render each one as
 * a collapsed panel instead of one very long block of text. The content is the
 * recovered contract/SV/trip data, ATR/FCI bytes, FID/OID/SFI map, product
 * lookup and a "why is this unknown" list with the raw bytes/APDU that failed
 * to map.
 */
public final class AtlasReport {

    public static final String TAG = "AtlasReport";

    /** One collapsible block of the decoded report. */
    public static final class Section {
        public final String title;
        public final String body;

        Section(String title, String body) {
            this.title = title;
            this.body = body;
        }
    }

    private static final Pattern MIFARE_PAGE =
            Pattern.compile("<List index=\"(\\d+)\">([0-9A-Fa-f]+)</List>");

    private AtlasReport() {
    }

    /**
     * All non-empty report sections in display order. The section bodies still
     * carry the original [n] labels so copied reports keep their references.
     */
    public static List<Section> sections(Card card) {
        List<Section> sections = new ArrayList<>();
        if (card == null) return sections;

        StringBuilder overview = new StringBuilder();
        appendHeader(overview, card);
        appendTransport(overview, card);
        add(sections, "Overview", overview);

        StringBuilder contracts = new StringBuilder();
        appendContracts(contracts, card);
        appendProductLookupReport(contracts, card);
        add(sections, "Contracts & product lookup", contracts);

        StringBuilder trips = new StringBuilder();
        appendTrips(trips, card);
        add(sections, "Trips & validations", trips);

        StringBuilder holder = new StringBuilder();
        appendEnvironment(holder, card);
        appendBestContractList(holder, card);
        appendEventFiles(holder, card);
        appendCounters(holder, card);
        add(sections, "Holder, events & counters", holder);

        StringBuilder mifare = new StringBuilder();
        appendMifareFiles(mifare, card);
        add(sections, "MIFARE pages & fields", mifare);

        StringBuilder storedValue = new StringBuilder();
        appendStoredValue(storedValue, card);
        add(sections, "Stored value", storedValue);

        StringBuilder files = new StringBuilder();
        appendFileMap(files, card);
        appendDeepEnumeration(files, card);
        appendRawFiles(files, card);
        add(sections, "Files & enumeration", files);

        StringBuilder perso = new StringBuilder();
        appendPersoMapping(perso, card);
        add(sections, "Perso profile mapping", perso);

        StringBuilder apdu = new StringBuilder();
        appendApduTrace(apdu, card);
        add(sections, "APDU trace", apdu);

        StringBuilder diagnostics = new StringBuilder();
        appendDiagnostics(diagnostics, card);
        add(sections, "Diagnostics & unknowns", diagnostics);

        return sections;
    }

    /** Full text report used by the copy action. */
    public static String fullReport(Card card) {
        StringBuilder sb = new StringBuilder();
        sb.append("ATLAS decoded view (PHYSICAL CARD)\n");
        sb.append("====================================\n\n");
        for (Section section : sections(card)) {
            sb.append("## ").append(section.title).append("\n");
            sb.append(section.body.trim()).append("\n\n");
        }
        sb.append("Reference: docs/atlas/02-apdu.md, 03-filesystem.md,\n");
        sb.append("04-stored-value.md, 06-atr-fci.md; card-image/profile.json.\n");
        return sb.toString();
    }

    private static void add(List<Section> sections, String title, StringBuilder body) {
        String text = body.toString().trim();
        if (!text.isEmpty()) sections.add(new Section(title, text));
    }

    private static void appendHeader(StringBuilder sb, Card card) {
        sb.append("[0] Card (physical card)\n");
        sb.append("  medium: physical OPUS / MIFARE card\n");
        sb.append("  type: ").append(card.getType()).append('\n');
        sb.append("  product code (legacy collapsed 16-bit): 0x")
                .append(String.format(Locale.US, "%04X", card.getProductCode())).append('\n');
        if (card.getProductNumber14() >= 0) {
            sb.append("  product number (real 14-bit NumeroProduit): ")
                    .append(card.getProductNumber14())
                    .append(" (0x")
                    .append(String.format(Locale.US, "%04X", card.getProductNumber14()))
                    .append(")\n");
        }
        if (card.getUid() != null) {
            sb.append("  NXP UID (pages 0-1): ")
                    .append(AtlasCatalog.hex(card.getUid()));
            if (card.getType() == Card.CardType.OCCASIONNELLE) {
                sb.append(" | BCC0=").append(card.isUidBcc0Valid() ? "OK" : "MISMATCH")
                        .append(" BCC1=").append(card.isUidBcc1Valid() ? "OK" : "MISMATCH");
            }
            sb.append('\n');
        }
        List<Contract> contracts = card.getContract();
        if (contracts != null && !contracts.isEmpty()) {
            Contract first = contracts.get(0);
            AtlasProductMap.Lookup lookup = first.getProductLookup();
            sb.append("  product name: ").append(first.getProductName()).append('\n');
            sb.append("  product lookup: ").append(lookup.summary()).append('\n');
            sb.append("  lookup operator: ").append(first.getProductOperatorId())
                    .append(" (ContractProvider/operator); legacy operator raw: ")
                    .append(first.getOperatorId()).append('\n');
        }
        if (card.getExpirationDate() != null) {
            sb.append("  expiration (file 0x2001): ")
                    .append(Utils.DateToStringNumber(card.getExpirationDate())).append('\n');
        }

        // ---- Identity: full UID/serial, ICC and application AID (G13) ----
        byte[] uid = extraBytes(card, "_uid");
        if (uid == null && card.getType() == Card.CardType.OCCASIONNELLE) {
            byte[][] pages = readMifarePages(card.getRawSerialize());
            if (pages != null && pages.length >= 3) {
                uid = new byte[]{
                        pages[0][0], pages[0][1], pages[0][2],
                        pages[1][0], pages[1][1], pages[1][2], pages[1][3]};
            }
        }
        for (String line : AtlasCatalog.describeUid(uid)) {
            sb.append("  ").append(line).append('\n');
        }
        byte[] icc = extraBytes(card, "_icc");
        if (icc != null && icc.length > 0) {
            sb.append("  ICC / card-ID record (").append(icc.length).append(" bytes): ")
                    .append(AtlasCatalog.hex(icc)).append('\n');
        }
        long reducedId = card.getID();
        if (reducedId != 0) {
            sb.append("  legacy 32-bit ID (from ICC bits 128..159): ")
                    .append(String.format(Locale.US, "0x%08X", reducedId))
                    .append(" (").append(reducedId).append(")\n");
        }
        byte[] aid = firstAid(card);
        if (aid != null) {
            String name = AtlasCatalog.aidName(aid);
            sb.append("  application DF name / AID: ").append(AtlasCatalog.hex(aid))
                    .append(" | ").append(AtlasCatalog.ascii(aid))
                    .append(name == null ? " (unmapped AID)" : " (" + name + ")")
                    .append('\n');
        } else {
            sb.append("  application DF name / AID: not captured\n");
            sb.append("    read-rule AID: A000000291D12404009101 (OPUS Transit)\n");
        }
        String tech = extraString(card, "_card_tech");
        if (tech == null) {
            tech = AtlasCatalog.describeTechnology(extraString(card, "_tech"),
                    extraBytes(card, "_atr_hist"), extraString(card, "_tag_description"));
        }
        sb.append("  card/application technology: ").append(tech).append('\n');
        String tagDesc = extraString(card, "_tag_description");
        if (tagDesc != null) sb.append("  tag description: ").append(tagDesc).append('\n');

        String enumerate = extraString(card, "_enumerate");
        sb.append("  enumeration marker: ")
                .append(enumerate == null ? "not present" : "present").append('\n');
        sb.append('\n');
    }

    private static void appendTransport(StringBuilder sb, Card card) {
        sb.append("[1] Transport / ATR / FCI\n");
        String uid = hexOf(card, "_uid");
        sb.append("  UID: ").append(uid == null ? "not captured" : uid).append('\n');

        byte[] hist = extraBytes(card, "_atr_hist");
        if (hist != null && hist.length > 0) {
            sb.append("  ISO-DEP historical bytes: ").append(AtlasCatalog.hex(hist))
                    .append(" | ").append(AtlasCatalog.ascii(hist)).append('\n');
        } else {
            sb.append("  ISO-DEP historical bytes: not captured\n");
            sb.append("    reason: card was not read with this build, or the tag\n");
            sb.append("    is MIFARE (no ISO-DEP ATS).\n");
        }
        byte[] hi = extraBytes(card, "_ats_hi");
        if (hi != null && hi.length > 0) {
            sb.append("  ATS / HiLayerResponse: ").append(AtlasCatalog.hex(hi)).append('\n');
            for (String line : AtlasCatalog.decodeAts(hi)) {
                sb.append("    ").append(line).append('\n');
            }
        }
        String atqa = hexOf(card, "_atqa");
        String sak = hexOf(card, "_sak");
        if (atqa != null) sb.append("  NFC-A ATQA: ").append(atqa).append('\n');
        if (sak != null) sb.append("  NFC-A SAK: ").append(sak).append('\n');
        String appData = hexOf(card, "_nfcb_appdata");
        String protocol = hexOf(card, "_nfcb_protocol");
        if (appData != null) sb.append("  NFC-B application data: ").append(appData).append('\n');
        if (protocol != null) sb.append("  NFC-B protocol info: ").append(protocol).append('\n');
        String tech = extraString(card, "_tech");
        if (tech != null) sb.append("  tech: ").append(tech).append('\n');

        if (card.getType() == Card.CardType.OCCASIONNELLE) {
            byte[][] pages = readMifarePages(card.getRawSerialize());
            for (String line : AtlasCatalog.decodeMifareUid(pages)) {
                sb.append("  ").append(line).append('\n');
            }
        }

        if (hist != null && hist.length > 0) {
            for (String line : AtlasCatalog.decodeAtr(hist)) {
                sb.append("  ATR: ").append(line).append('\n');
            }
        }
        sb.append("  ATLAS reference ATR: 3B 1B 11 'SOMATLAS200' (T=0),\n");
        sb.append("                       3B 9B 11 81 01 'SOMATLAS200' (T=1)\n");

        String fci = firstFci(card, new String[]{
                "_fci_2020", "_fci_2010", "_fci_2001", "_fci_202A"});
        if (fci != null && fci.length() > 4) {
            sb.append("\n  FCI/FCP decode (first SELECT response):\n");
            for (String line : AtlasCatalog.parseTlv(Utils.HexStringToByteArray(fci))) {
                sb.append("    ").append(line).append('\n');
            }
        } else {
            sb.append("\n  FCI/FCP: no SELECT response captured\n");
        }

        // Every captured SELECT response is decoded as BER-TLV so unknown
        // tags and truncation are visible instead of being hidden.
        List<Map.Entry<String, byte[]>> fcis = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : card.getExtraData().entrySet()) {
            if (!e.getKey().startsWith("_fci_")) continue;
            byte[] value = e.getValue();
            if (value == null || value.length <= 4) continue;
            if (!is9000(value)) continue;
            fcis.add(e);
        }
        if (!fcis.isEmpty()) {
            sb.append("\n  All captured FCI/FCP responses:\n");
            for (Map.Entry<String, byte[]> e : fcis) {
                byte[] value = stripSw(e.getValue());
                sb.append("    ").append(e.getKey()).append(" (")
                        .append(value.length).append(" bytes)\n");
                for (String line : AtlasCatalog.parseTlv(value)) {
                    sb.append("      ").append(line).append('\n');
                }
            }
        }
        sb.append('\n');
    }

    private static void appendContracts(StringBuilder sb, Card card) {
        sb.append("[2] Contracts / ticket fields\n");
        List<Contract> contracts = card.getContract();
        if (contracts == null || contracts.isEmpty()) {
            sb.append("  no contract records\n\n");
            return;
        }
        for (int i = 0; i < contracts.size(); i++) {
            Contract c = contracts.get(i);
            sb.append("  Contract ").append(i).append('\n');
            sb.append("    source: ")
                    .append(i < 4 ? "FID 0x2020 / SFI 0x4D contract/subscription EF"
                            : "unknown contract slot")
                    .append('\n');
            if (c.getRawHex() != null) {
                sb.append("    raw: ").append(c.getRawHex()).append('\n');
            }
            if (c.getDecodeError() != null) {
                sb.append("    DECODE ERROR: ").append(c.getDecodeError()).append('\n');
            }
            sb.append("    generalBitmap: 0b")
                    .append(Integer.toBinaryString(c.getContractGeneralBitmap()))
                    .append(" (0x")
                    .append(Integer.toHexString(c.getContractGeneralBitmap()).toUpperCase(Locale.US))
                    .append(")\n");
            sb.append("    provider: ").append(c.getContractProvider()).append('\n');
            // G18: the product/lookup operator is the Atlas ContractProvider
            // for OPUS and the FixedArea issuer/network value for MIFARE.
            // The legacy bit-9 getter is still shown, explicitly labelled.
            int op = c.getProductOperatorId();
            String opName = AtlasCatalog.operatorName(op);
            if (opName == null) opName = c.getOperatorName();
            sb.append("    operator (resolved): ").append(op)
                    .append(opName == null ? " (unknown operator)" : " " + opName)
                    .append('\n');
            if (c.getOperatorRole() != null) {
                sb.append("    operator role: ").append(c.getOperatorRole()).append('\n');
            }
            sb.append("    legacy operator raw (bit 9 / page 5): ")
                    .append(c.getOperatorId())
                    .append(" | ContractProvider: ").append(c.getContractProvider())
                    .append('\n');
            sb.append("    ContractTariff / product code: 0x")
                    .append(String.format(Locale.US, "%04X", c.getContractTariff())).append('\n');
            sb.append("    product name: ").append(c.getProductName()).append('\n');
            AtlasProductMap.Lookup lookup = c.getProductLookup();
            sb.append("    product lookup: ").append(lookup.summary()).append('\n');
            sb.append("    lookup operator: ").append(c.getProductOperatorId())
                    .append(" | legacy operator raw: ").append(c.getOperatorId())
                    .append('\n');
            sb.append("    validity bitmap: ").append(c.getValidityBitmap())
                    .append(" (start=").append((c.getValidityBitmap() & 1) != 0)
                    .append(", end=").append((c.getValidityBitmap() & 2) != 0)
                    .append(")\n");
            sb.append("    validity start: ")
                    .append(c.getValidityStart() == null ? "none"
                            : Utils.DateToStringNumber(c.getValidityStart()))
                    .append(" (days=").append(c.getStartDays()).append(")\n");
            sb.append("    validity end: ")
                    .append(c.getValidityEnd() == null ? "none"
                            : Utils.DateToStringNumber(c.getValidityEnd()))
                    .append(" (days=").append(c.getEndDays()).append(")\n");
            // G15.17: FixedArea DDV/DLU for MIFARE records.
            if (c.getDdvDays() >= 0) {
                sb.append("    FixedArea DDV (validity start): ")
                        .append(c.getDdv() == null ? "none"
                                : Utils.DateToStringNumber(c.getDdv()))
                        .append(" (days=").append(c.getDdvDays()).append(")\n");
            }
            if (c.getDluDays() >= 0) {
                sb.append("    FixedArea DLU (validity end): ")
                        .append(c.getDlu() == null ? "none"
                                : Utils.DateToStringNumber(c.getDlu()))
                        .append(" (days=").append(c.getDluDays()).append(")\n");
            }
            if (c.getProductNumber14() >= 0) {
                sb.append("    product number (real 14-bit): ")
                        .append(c.getProductNumber14())
                        .append(" | legacy 16-bit: 0x")
                        .append(String.format(Locale.US, "%04X", c.getProductCode()))
                        .append('\n');
            }
            if (c.isPage3CapabilityContainer()) {
                sb.append("    page 3: NTAG Capability Container; ticket bitmap NOT decoded\n");
            }
            sb.append("    saleAgent=").append(c.getSaleAgent())
                    .append(" usedCounter=").append(c.getUsedCounter())
                    .append(" useLimit=").append(c.getUseLimit())
                    .append(" score=").append(c.getScore())
                    .append("  [legacy interpretation]\n");
            if (c.getSaleDate() != null) {
                sb.append("    saleDate: ").append(Utils.DateToStringNumber(c.getSaleDate())).append('\n');
            }
            sb.append("    contractContext: 0x")
                    .append(String.format(Locale.US, "%02X", c.getContractContext())).append('\n');

            // Recovered OPUS contract bitfields (AtlasContract).
            AtlasContract.Fields af = c.getAtlasFields();
            if (af != null) {
                sb.append("    -- recovered contract fields --\n");
                sb.append("    contractBitmap: 0b")
                        .append(Integer.toBinaryString(c.getContractBitmap()))
                        .append(" (provider=").append(af.hasProvider())
                        .append(", tariff=").append(af.hasTariff())
                        .append(", validity=").append(af.hasValidity())
                        .append(", details=").append(af.hasDetails()).append(")\n");
                sb.append("    ContractDataBitmap: 0x")
                        .append(c.getContractDataBitmap() < 0 ? "n/a"
                                : String.format(Locale.US, "%03X", c.getContractDataBitmap()))
                        .append(c.getContractDataBitmap() < 0 ? ""
                                : " (0b" + Integer.toBinaryString(c.getContractDataBitmap()) + ")")
                        .append(" | low counter bits: 0x")
                        .append(c.getCounterBits() < 0 ? "n/a"
                                : String.format(Locale.US, "%02X", c.getCounterBits()))
                        .append('\n');
                sb.append("    contract status: ").append(c.getContractStatus());
                if (c.getContractStatusName() != null) {
                    sb.append(" (").append(c.getContractStatusName()).append(')');
                }
                sb.append('\n');
                if (af.unknownCHex != null) {
                    sb.append("    unknownC (36 bits): ").append(af.unknownCHex).append('\n');
                }
                if (af.unknownDHex != null) {
                    sb.append("    unknownD (36 bits): ").append(af.unknownDHex).append('\n');
                }
                if (af.saleAgent != null) {
                    sb.append("    ContractData_SaleAgent: ").append(af.saleAgent).append('\n');
                }
                if (af.saleSecureDevice != null) {
                    sb.append("    ContractData_SaleSecureDevice: ")
                            .append(String.format(Locale.US, "%08X", af.saleSecureDevice))
                            .append('\n');
                }
                if (af.reloadDateDays != null && af.reloadDateDays > 0) {
                    sb.append("    ContractData_ReloadDate: ")
                            .append(Utils.DateToStringNumber(
                                    Utils.intToDateTime(af.reloadDateDays, 0))).append('\n');
                }
                if (af.validityLimitDays != null && af.validityLimitDays > 0) {
                    sb.append("    ContractData_ValidityLimitDate: ")
                            .append(Utils.DateToStringNumber(
                                    Utils.intToDateTime(af.validityLimitDays, 0))).append('\n');
                }
                if (af.endInhibitionDays != null && af.endInhibitionDays > 0) {
                    sb.append("    ContractData_EndInhibitionDate: ")
                            .append(Utils.DateToStringNumber(
                                    Utils.intToDateTime(af.endInhibitionDays, 0))).append('\n');
                }
                if (af.inhibition != null) {
                    sb.append("    ContractData_Inhibition: ")
                            .append(af.inhibition != 0).append('\n');
                }
                if (af.used != null) {
                    sb.append("    ContractData_Used: ").append(af.used).append('\n');
                }
                if (af.saleTimeMinutes != null) {
                    int h = af.saleTimeMinutes / 60;
                    int m = af.saleTimeMinutes % 60;
                    sb.append("    recovered saleTime: ")
                            .append(String.format(Locale.US, "%02d:%02d", h, m))
                            .append(" (raw ").append(af.saleTimeMinutes).append(")\n");
                }
                sb.append("    ticket slots: ").append(c.getTicketSummary()).append('\n');
                if (c.getTicketSlotHex() != null && !c.getTicketSlotHex().isEmpty()) {
                    sb.append("    ticket slot raw: ").append(c.getTicketSlotHex()).append('\n');
                }
                if (c.getTicketValidityHex() != null && !c.getTicketValidityHex().isEmpty()) {
                    sb.append("    ticket validity raw: ").append(c.getTicketValidityHex())
                            .append(" (per-ticket semantics not published)\n");
                }
                if (c.getTicketTailHex() != null && !c.getTicketTailHex().isEmpty()) {
                    sb.append("    ticket tail raw: ").append(c.getTicketTailHex()).append('\n');
                }
                sb.append("    zones / transfer flags: not present in the recovered\n");
                sb.append("    OPUS contract record; left unknown instead of guessed.\n");
                for (String note : af.notes) {
                    sb.append("    note: ").append(note).append('\n');
                }
            }
            sb.append("    subscription: ").append(c.isSubscription())
                    .append(" | valid: ").append(c.isValid())
                    .append(" | tickets remaining: ").append(c.getNbTicket()).append('\n');
            sb.append("    ticket source: ")
                    .append(i < 4 ? "FID 0x202" + (char) ('A' + i) + " record 1"
                            : "unknown")
                    .append('\n');
            if (c.getValidityDate() != null) {
                sb.append("    displayed validity: ")
                        .append(Utils.DateToStringNumber(c.getValidityDate())).append('\n');
            }
            sb.append('\n');
        }
    }

    /**
     * G3/G4 diagnostics: the product map itself, the ARTM fallback status and
     * one row per contract with the exact lookup source and raw code/operator.
     */
    private static void appendProductLookupReport(StringBuilder sb, Card card) {
        sb.append("[2c] product_lookup_report (G3/G4)\n");
        AtlasProductMap map = Contract.getProductMap();
        if (map == null) {
            sb.append("  product_codes.xml: not loaded\n");
        } else {
            sb.append("  product_codes.xml: ").append(map.mappedCount())
                    .append(" mapped (").append(map.operatorEntryCount())
                    .append(" operator-scoped, ").append(map.globalEntryCount())
                    .append(" global), ").append(map.unmappedCount())
                    .append(" explicitly unmapped\n");
            AtlasArtmCatalog artm = map.artmCatalog();
            if (artm == null || artm.size() == 0) {
                sb.append("  ARTM catalog: not loaded (zone/type/price fallback disabled)\n");
            } else {
                sb.append("  ARTM catalog: loaded (").append(artm.size())
                        .append(" TitreIds; TitreId is not ContractTariff)\n");
            }
            for (AtlasProductMap.Entry e : map.unmappedEntries()) {
                sb.append("  explicit unmapped: operator=").append(e.operatorId)
                        .append(" code=0x").append(e.codeHex())
                        .append(" reason=").append(e.reason == null ? "n/a" : e.reason)
                        .append('\n');
            }
        }

        List<Contract> contracts = card.getContract();
        if (contracts == null || contracts.isEmpty()) {
            sb.append("  no contract records\n\n");
            return;
        }
        for (int i = 0; i < contracts.size(); i++) {
            Contract c = contracts.get(i);
            AtlasProductMap.Lookup lookup = c.getProductLookup();
            sb.append("  contract ").append(i)
                    .append(": operator=").append(lookup.operatorId)
                    .append(" code=0x").append(lookup.codeHex())
                    .append(" source=").append(lookup.source.label)
                    .append(" name=")
                    .append(lookup.name == null ? "UNKNOWN" : "\"" + lookup.name + "\"")
                    .append(" | legacy operator=").append(c.getOperatorId())
                    .append(" raw provider=").append(c.getContractProvider());
            if (c.getOperatorRole() != null) {
                sb.append(" role=").append(c.getOperatorRole());
            }
            sb.append('\n');
            if (lookup.source == AtlasProductMap.Source.UNKNOWN) {
                sb.append("    why unknown: ")
                        .append(lookup.detail == null ? "no mapping" : lookup.detail)
                        .append('\n');
                sb.append("    ARTM fallback: ")
                        .append(map != null && map.hasArtm()
                                ? "available, but zone/type/price are not present "
                                + "in the recovered contract record"
                                : "catalog not loaded")
                        .append('\n');
            }
            if (lookup.artmTitreId != null) {
                sb.append("    ARTM match: TitreId=").append(lookup.artmTitreId)
                        .append(" name=\"").append(lookup.name).append("\"")
                        .append(" (matched by zone/type/price, not by product code)\n");
            }
        }
        sb.append("  note: OPUS lookup operator is ContractProvider; MIFARE uses the\n");
        sb.append("  FixedArea network/issuer value. The legacy Contract.getOperatorId()\n");
        sb.append("  (OPUS bit 9 / MIFARE page 5) is shown as raw only, not used for lookup.\n\n");
    }

    private static void appendTrips(StringBuilder sb, Card card) {
        sb.append("[2b] Transit / trip records (OPUS event layout)\n");
        ArrayList<Trip> trips = card.getTrip();
        if (trips == null || trips.isEmpty()) {
            sb.append("  no transit records decoded\n\n");
            return;
        }
        for (int i = 0; i < trips.size(); i++) {
            Trip t = trips.get(i);
            AtlasTrip.Opus ev = t.getAtlasTrip();
            sb.append("  Trip ").append(i).append('\n');
            sb.append("    source: FID 0x2010 / SFI 0x45 event record\n");
            if (t.getDateTime() != null) {
                sb.append("    date/time: ").append(Utils.DateToStringNumber(t.getDateTime()))
                        .append(' ').append(Utils.TimeToString(t.getDateTime())).append('\n');
            }
            sb.append("    operator: ").append(t.getOperatorId())
                    .append(" | serviceProvider: ").append(t.getServiceProvider())
                    .append(" | route/bus: ").append(t.getRouteNumber()).append('\n');
            sb.append("    transfer: ").append(t.getTransfer())
                    .append(" | contract pointer: ").append(t.getContractPointer())
                    .append(" | eventCode candidate: ").append(t.getEventCodeCandidate())
                    .append(" | validation result candidate: ")
                    .append(t.getValidationResultCandidate()).append('\n');
            if (t.getFirstStampDateTime() != null) {
                sb.append("    first stamp: ")
                        .append(Utils.DateToStringNumber(t.getFirstStampDateTime()))
                        .append(' ').append(Utils.TimeToString(t.getFirstStampDateTime()))
                        .append('\n');
            }
            if (ev != null) {
                sb.append("    dateDays=").append(ev.dateDays)
                        .append(" timeMinutes=").append(ev.timeMinutes)
                        .append(" unknownX=0x").append(String.format(Locale.US, "%05X", ev.unknownX))
                        .append(" bitmap=0b").append(Integer.toBinaryString(ev.bitmap)).append('\n');
                if (ev.unknownA != null) sb.append("    UnknownA (8): ").append(ev.unknownA).append('\n');
                if (ev.unknownB != null) sb.append("    UnknownB (8): ").append(ev.unknownB).append('\n');
                if (ev.unknownC != null) sb.append("    UnknownC (16): ").append(ev.unknownC).append('\n');
                if (ev.unknownD != null) sb.append("    UnknownD (16): ").append(ev.unknownD).append('\n');
                if (ev.unknownE != null) sb.append("    UnknownE (16): ").append(ev.unknownE).append('\n');
                if (ev.simulation != null) sb.append("    simulation: ").append(ev.simulation).append('\n');
                if (ev.unknownF != null) sb.append("    UnknownF: ").append(ev.unknownF).append('\n');
                if (ev.unknownG != null) sb.append("    UnknownG: ").append(ev.unknownG).append('\n');
                if (ev.unknownH != null) sb.append("    UnknownH: ").append(ev.unknownH).append('\n');
                if (ev.unknownI != null) sb.append("    UnknownI: ").append(ev.unknownI).append('\n');
                if (ev.fareAmountCandidate() == null) {
                    sb.append("    fare: not present in this OPUS event bitmap\n");
                }
                for (String note : ev.notes) {
                    sb.append("    note: ").append(note).append('\n');
                }
                if (t.getRawHex() != null) {
                    sb.append("    raw: ").append(t.getRawHex()).append('\n');
                }
            }
            sb.append('\n');
        }
    }

    // ------------------------------------------------------------------
    // G10 — Environment, BestContractList, Events, Counters, MIFARE areas
    // ------------------------------------------------------------------

    private static void appendEnvironment(StringBuilder sb, Card card) {
        sb.append("[3a] Environment / Holder (SFI 07 / EF 0x2001)\n");
        byte[] raw = extraBytes(card, "_environment");
        if (raw == null) raw = extraBytes(card, "_readrule_environment");
        if (raw == null) raw = rawXmlTagBytes(card, "Expiration");
        if (raw == null || raw.length == 0) {
            sb.append("  not captured (card was read with an older build, or the\n");
            sb.append("  Environment record was empty).\n\n");
            return;
        }
        AtlasFiles.Environment env = AtlasFiles.decodeEnvironment(raw);
        sb.append("  raw: ").append(AtlasCatalog.hex(raw)).append('\n');
        if (env.error != null) sb.append("  DECODE ERROR: ").append(env.error).append('\n');
        sb.append("  EnvVersionNumber: ").append(env.version).append('\n');
        sb.append("  EnvGeneralBitmapINVALIDATED: 0x")
                .append(env.generalBitmap == null ? "?"
                        : Integer.toHexString(env.generalBitmap).toUpperCase(Locale.US))
                .append(" (invalidated flag is not decoded by the recovered schema)\n");
        sb.append("  EnvNetworkId (24-bit BCD): ")
                .append(env.networkIdBcd() == null ? "?" : env.networkIdBcd()).append('\n');
        sb.append("  EnvApplicationIssuerId: ").append(env.applicationIssuerId).append('\n');
        if (env.validityEndDays != null && env.validityEndDays > 0) {
            sb.append("  EnvApplicationValidityEndDate: ")
                    .append(Utils.DateToStringNumber(
                            Utils.intToDateTime(env.validityEndDays, 0)))
                    .append(" (days=").append(env.validityEndDays).append(")\n");
        } else {
            sb.append("  EnvApplicationValidityEndDate: none/0\n");
        }
        sb.append("  EnvDataBitmap: ").append(env.dataBitmap).append('\n');
        sb.append("  EnvDataCardStatus: ").append(env.cardStatus).append('\n');
        sb.append("  EnvData_CardLogo: 0x")
                .append(env.cardLogo == null ? "?" : String.format(Locale.US, "%02X", env.cardLogo))
                .append('\n');
        sb.append("  EnvData_CardUtilisation: ").append(env.cardUtilisation).append('\n');
        sb.append("  HolderGeneralBitmap: 0x")
                .append(env.holderGeneralBitmap == null ? "?"
                        : String.format(Locale.US, "%02X", env.holderGeneralBitmap))
                .append(" | HolderBirthBitmap: ")
                .append(env.holderBirthBitmap).append('\n');
        if (env.holderBirthDateRaw != null) {
            sb.append("  HolderBirthDate (DateF packed field): 0x")
                    .append(String.format(Locale.US, "%08X", env.holderBirthDateRaw))
                    .append(" (calendar interpretation not published)\n");
        }
        sb.append("  HolderProfiles count field: ").append(env.holderProfilesCount).append('\n');
        for (int i = 0; i < env.holderProfiles.size(); i++) {
            AtlasFiles.HolderProfile p = env.holderProfiles.get(i);
            sb.append("    profile ").append(i + 1)
                    .append(": bitmap=").append(p.bitmap)
                    .append(" number=").append(p.number);
            if (p.dateDays != null && p.dateDays > 0) {
                sb.append(" date=").append(Utils.DateToStringNumber(
                        Utils.intToDateTime(p.dateDays, 0)));
            } else {
                sb.append(" date=none");
            }
            if (!p.present()) sb.append(" (bitmap 0 / not present)");
            sb.append('\n');
        }
        if (env.truncated) {
            sb.append("  TRUNCATED: holder/profile array is shorter than the\n");
            sb.append("  recovered 211-bit schema; raw prefix kept.\n");
        }
        for (String note : env.notes) sb.append("  note: ").append(note).append('\n');
        sb.append('\n');
    }

    private static void appendBestContractList(StringBuilder sb, Card card) {
        sb.append("[3b] BestContractList (SFI 1E)\n");
        byte[] raw = extraBytes(card, "_bcl");
        if (raw == null) raw = extraBytes(card, "sfi_1E_rec1");
        if (raw == null || raw.length == 0) {
            sb.append("  not captured (physical read-rule file SFI 1E was not read,\n");
            sb.append("  or the card did not return it).\n\n");
            return;
        }
        AtlasFiles.BestContractList bcl = AtlasFiles.decodeBestContractList(raw);
        sb.append("  raw: ").append(bcl.rawHex()).append('\n');
        sb.append("  BestContractSize: ").append(bcl.size).append('\n');
        for (AtlasFiles.BestContract c : bcl.contracts) {
            sb.append("    entry ").append(c.index)
                    .append(": BCBitmap=0x")
                    .append(c.bitmap == null ? "?"
                            : Integer.toHexString(c.bitmap).toUpperCase(Locale.US))
                    .append(" provider=").append(c.tariffProvider)
                    .append(" tariffType=0x")
                    .append(c.tariffType == null ? "?"
                            : String.format(Locale.US, "%04X", c.tariffType))
                    .append(" priority=").append(c.tariffPriority)
                    .append(" contractPointer=").append(c.contractPointer)
                    .append(c.present() ? "" : " (absent bitmap)").append('\n');
        }
        if (bcl.truncated) sb.append("  TRUNCATED: raw bytes kept in the record dump.\n");
        for (String note : bcl.notes) sb.append("  note: ").append(note).append('\n');
        sb.append('\n');
    }

    private static void appendEventFiles(StringBuilder sb, Card card) {
        sb.append("[3c] Event log (SFI 09 / EF 0x2010)\n");
        boolean any = false;
        for (int rec = 1; rec <= 4; rec++) {
            byte[] raw = extraBytes(card, "_readrule_event_" + rec);
            if (raw == null) raw = extraBytes(card, String.format(Locale.US, "sfi_09_rec%d", rec));
            if (raw == null || raw.length == 0) continue;
            any = true;
            AtlasFiles.EventLog ev = AtlasFiles.decodeEventLog(raw);
            sb.append("  event ").append(rec).append(" raw: ")
                    .append(AtlasCatalog.hex(raw)).append('\n');
            if (ev.dateDays != null && ev.dateDays > 0) {
                sb.append("    EventDateStamp: ")
                        .append(Utils.DateToStringNumber(Utils.intToDateTime(ev.dateDays, 0)))
                        .append(" (days=").append(ev.dateDays).append(")\n");
            } else {
                sb.append("    EventDateStamp: empty/0\n");
            }
            if (ev.timeMinutes != null) {
                sb.append("    EventTimeStamp: ")
                        .append(String.format(Locale.US, "%02d:%02d",
                                ev.timeMinutes / 60, ev.timeMinutes % 60))
                        .append(" (raw ").append(ev.timeMinutes).append(")\n");
            }
            sb.append("    EventGeneralBitmap: 0b")
                    .append(ev.generalBitmap == null ? "?" : Integer.toBinaryString(ev.generalBitmap))
                    .append('\n');
            for (Map.Entry<String, Integer> e : ev.fields.entrySet()) {
                sb.append("    ").append(e.getKey()).append(": ")
                        .append(e.getValue()).append('\n');
            }
            if (ev.truncated) sb.append("    TRUNCATED: raw kept above.\n");
            for (String note : ev.notes) sb.append("    note: ").append(note).append('\n');
        }
        if (!any) {
            sb.append("  no read-rule Event record captured (the 0x2010 trip\n");
            sb.append("  decoder in [2b] still applies).\n");
        }
        sb.append('\n');
    }

    private static void appendCounters(StringBuilder sb, Card card) {
        sb.append("[3d] Counters (SFI 19 / ContractDataValidityJourneys)\n");
        byte[] raw = extraBytes(card, "_readrule_counters");
        if (raw == null) raw = extraBytes(card, "sfi_19_rec1");
        if (raw == null || raw.length == 0) {
            sb.append("  not captured\n\n");
            return;
        }
        sb.append("  raw: ").append(AtlasCatalog.hex(raw)).append('\n');
        List<AtlasFiles.Counter> counters = AtlasFiles.decodeCounters(raw);
        for (int i = 0; i < counters.size(); i++) {
            AtlasFiles.Counter c = counters.get(i);
            sb.append("    counter ").append(i + 1).append(": ");
            if (c.truncated) sb.append("TRUNCATED raw=").append(c.rawHex());
            else sb.append(c.value).append(" (raw ").append(c.rawHex()).append(")");
            sb.append('\n');
        }
        sb.append("  note: the read-rule 19 record is split into four 3-byte\n");
        sb.append("  counters, matching the four contract slots (xp.e).\n\n");
    }

    private static void appendMifareFiles(StringBuilder sb, Card card) {
        if (card.getType() != Card.CardType.OCCASIONNELLE) return;
        sb.append("[3e] MIFARE FixedArea / VariableArea (pages 5-15)\n");
        byte[][] pages = readMifarePages(card.getRawSerialize());
        if (pages == null || pages.length < 8) {
            sb.append("  not available (raw MIFARE pages missing)\n\n");
            return;
        }
        byte[] fixed = new byte[12];
        for (int i = 0; i < 3; i++) {
            if (pages[5 + i] == null || pages[5 + i].length < 4) {
                sb.append("  FixedArea TRUNCATED at page ").append(5 + i).append('\n');
                break;
            }
            System.arraycopy(pages[5 + i], 0, fixed, i * 4, 4);
        }
        AtlasFiles.FixedArea fa = AtlasFiles.decodeFixedArea(fixed, card.getProductCode());
        sb.append("  FixedArea raw (pages 5-7): ").append(AtlasCatalog.hex(fa.raw)).append('\n');
        for (AtlasFiles.Field f : fa.fields) {
            sb.append("    ").append(String.format(Locale.US, "%-28s", f.name))
                    .append(": ").append(formatFixedField(f)).append('\n');
        }
        if (fa.truncated) sb.append("  FixedArea TRUNCATED: raw prefix kept.\n");

        AtlasFiles.VariableArea va = AtlasFiles.decodeVariableArea(pages);
        sb.append("  VariableArea raw (pages 8-15): ")
                .append(AtlasCatalog.hex(va.raw)).append('\n');
        for (AtlasFiles.Slot slot : va.slots) {
            sb.append("    ").append(slot.name).append(": ").append(slot.rawHex()).append('\n');
        }
        sb.append("  note: the two trip slots are decoded in [2b]; the page 10/14\n");
        sb.append("  tail bytes remain raw (G15).\n\n");
    }

    /**
     * G20 summary + per-file report produced by the FCI-first enumeration.
     * Each file block names its type, SFI, status word, role, records, decode
     * result and an explicit reason when the card did not return it.
     */
    private static void appendDeepEnumeration(StringBuilder sb, Card card) {
        sb.append("[4a] FCI-first deep enumeration (G20)\n");
        String summary = extraString(card, "_enum_summary");
        String report = extraString(card, "_enum_report");
        boolean requested = extraString(card, "_enumerate") != null;
        if (summary == null && report == null) {
            sb.append("  not captured: ")
                    .append(requested
                            ? "the enumeration ran but produced no summary (old build?)"
                            : "deep enumeration was not requested for this read")
                    .append('\n');
            sb.append("  how to capture: launch the reader with the\n");
            sb.append("  fullEnumeration extra (long-press / debug entry), then re-scan.\n\n");
            return;
        }
        if (summary != null) {
            sb.append("  summary: ").append(summary).append('\n');
        }
        String mode = extraString(card, "_enum_mode");
        if (mode != null) sb.append("  mode: ").append(mode).append('\n');
        String discovery = extraString(card, "_enum_discovery");
        if (discovery != null) sb.append("  discovery: ").append(discovery).append('\n');
        String probes = extraString(card, "_enum_probes");
        if (probes != null) sb.append("  probes: ").append(probes).append('\n');
        String found = extraString(card, "_found_files");
        if (found != null) {
            sb.append("  found EF FIDs: ")
                    .append(found.isEmpty() ? "none" : found).append('\n');
        }
        byte[] directory = extraBytes(card, "_directory");
        if (directory != null && directory.length > 0) {
            sb.append("  directory EF raw: ")
                    .append(AtlasCatalog.hex(directory, 96)).append('\n');
        }

        if (report != null && !report.isEmpty()) {
            sb.append("  per-file entries:\n");
            for (String line : report.split("\n")) {
                sb.append("  ").append(line).append('\n');
            }
        } else {
            sb.append("  per-file entries: report body missing; compact entries:\n");
            List<String> keys = new ArrayList<>();
            for (String key : card.getExtraData().keySet()) {
                if (key.startsWith("enum_") && !key.contains("_rec")) keys.add(key);
            }
            java.util.Collections.sort(keys);
            for (String key : keys) {
                sb.append("    ").append(extraString(card, key)).append('\n');
            }
        }
        sb.append('\n');
    }

    private static void appendRawFiles(StringBuilder sb, Card card) {
        sb.append("[4b] Raw captured files (FID / SFI + hex)\n");
        int shown = 0;
        for (Map.Entry<String, byte[]> e : card.getExtraData().entrySet()) {
            String key = e.getKey();
            byte[] value = e.getValue();
            if (value == null || value.length == 0) continue;
            boolean file = (key.startsWith("f") && key.length() == 5)
                    || key.startsWith("contract_")
                    || key.startsWith("sfi_")
                    || (key.startsWith("enum_") && key.contains("_rec"));
            if (!file) continue;
            String label;
            int fid = -1, sfi = -1, rec = -1;
            if (key.startsWith("f") && key.length() == 5) {
                fid = parseHex(key.substring(1));
                label = String.format(Locale.US, "FID 0x%04X", fid);
            } else if (key.startsWith("enum_")) {
                String rest = key.substring("enum_".length());
                int us = rest.indexOf("_rec");
                String idPart = us >= 0 ? rest.substring(0, us) : rest;
                if (us >= 0) {
                    try { rec = Integer.parseInt(rest.substring(us + 4)); }
                    catch (NumberFormatException ignored) { }
                }
                if (idPart.startsWith("sfi_")) {
                    sfi = parseHex(idPart.substring("sfi_".length()));
                    label = String.format(Locale.US, "SFI 0x%02X", sfi);
                    String role = AtlasCatalog.readRuleRole(sfi);
                    if (role != null) label += " (" + role + ")";
                } else {
                    fid = parseHex(idPart);
                    label = String.format(Locale.US, "FID 0x%04X", fid);
                }
                if (rec > 0) label += " rec " + rec;
            } else if (key.startsWith("contract_")) {
                String rest = key.substring("contract_".length());
                int us = rest.indexOf("_rec");
                String fidPart = us >= 0 ? rest.substring(0, us) : rest;
                fid = parseHex(fidPart);
                if (us >= 0) {
                    try { rec = Integer.parseInt(rest.substring(us + 4)); }
                    catch (NumberFormatException ignored) { }
                }
                label = String.format(Locale.US, "FID 0x%04X", fid)
                        + (rec > 0 ? " rec " + rec : "");
            } else {
                // sfi_07_rec1
                String rest = key.substring("sfi_".length());
                int us = rest.indexOf("_rec");
                if (us > 0) {
                    sfi = parseHex(rest.substring(0, us));
                    try { rec = Integer.parseInt(rest.substring(us + 4)); }
                    catch (NumberFormatException ignored) { }
                }
                label = String.format(Locale.US, "SFI 0x%02X", sfi)
                        + (rec > 0 ? " rec " + rec : "");
                String role = AtlasCatalog.readRuleRole(sfi);
                if (role != null) label += " (" + role + ")";
            }
            AtlasCatalog.FileInfo info = fid >= 0 ? AtlasCatalog.findFid(fid) : null;
            if (info != null) label += " " + info.name;
            else if (fid >= 0) label += " UNKNOWN FID (not in the recovered map)";
            sb.append("  ").append(label).append(" [").append(value.length)
                    .append(" bytes]: ").append(AtlasCatalog.hex(value, 96)).append('\n');
            shown++;
        }
        if (shown == 0) sb.append("  no raw FID/SFI records captured\n");
        sb.append('\n');
    }

    private static String formatFixedField(AtlasFiles.Field f) {
        switch (f.format) {
            case "hex":
                return String.format(Locale.US, "0x%X", f.value);
            case "decimal":
                return Long.toString(f.value);
            case "bool":
                return f.value != 0 ? "true" : "false";
            case "bitmap": {
                String bin = Long.toBinaryString(f.value);
                while (bin.length() < 6) bin = "0" + bin;
                return bin + " = " + f.value;
            }
            case "date": {
                if (f.value <= 0) return "none";
                return Utils.DateToStringNumber(Utils.intToDateTime((int) f.value, 0));
            }
            default:
                return Long.toString(f.value);
        }
    }

    private static byte[] firstAid(Card card) {
        byte[] aid = card.getExtraData().get("_aid");
        if (aid != null && aid.length > 0) return aid;
        for (String key : new String[]{"_fci_opus", "_fci_select"}) {
            byte[] fci = card.getExtraData().get(key);
            if (fci != null) {
                byte[] found = AtlasCatalog.extractAid(stripSw(fci));
                if (found != null && found.length > 0) return found;
            }
        }
        return null;
    }

    private static boolean is9000(byte[] response) {
        return response != null && response.length >= 2
                && (response[response.length - 2] & 0xFF) == 0x90
                && (response[response.length - 1] & 0xFF) == 0x00;
    }

    private static byte[] stripSw(byte[] response) {
        if (!is9000(response)) return response;
        byte[] data = new byte[response.length - 2];
        System.arraycopy(response, 0, data, 0, data.length);
        return data;
    }

    private static byte[] rawXmlTagBytes(Card card, String tag) {
        String raw = card.getRawSerialize();
        if (raw == null) return null;
        Matcher m = Pattern.compile("<" + tag + ">([0-9A-Fa-f]+)</" + tag + ">").matcher(raw);
        if (!m.find()) return null;
        try {
            return Utils.HexStringToByteArray(m.group(1));
        } catch (Exception e) {
            return null;
        }
    }

    private static void appendStoredValue(StringBuilder sb, Card card) {
        sb.append("[3] Stored value (Calypso SVGet, INS 0x7C)\n");
        String probeError = extraString(card, "_sv_probe_error");
        if (probeError != null) {
            sb.append("  probe error: ").append(probeError).append('\n');
            sb.append("  why unknown: the NFC stack rejected the read-only probe.\n\n");
            return;
        }
        String mode = extraString(card, "_sv_get_mode");
        String sw = extraString(card, "_sv_get_sw");
        if (sw == null) {
            sb.append("  not available: no SVGet response was captured.\n");
            sb.append("  probe APDU: 00 7C 00 09 1E (v1 debit)\n");
            sb.append("  why unknown: read did not reach the SV probe, or the\n");
            sb.append("  card was scanned with an older build.\n\n");
            return;
        }
        boolean v2 = "v2".equals(mode);
        sb.append("  probe APDU: ").append(v2
                ? "00 7C 01 09 3E (v2 debit)" : "00 7C 00 09 1E (v1 debit)").append('\n');
        sb.append("  status word: ").append(sw);
        int swVal = parseHex(sw);
        String swName = AtlasCatalog.swName(swVal);
        if (swName != null) sb.append(" (").append(swName).append(')');
        sb.append('\n');
        byte[] data = extraBytes(card, "_sv_get");
        if (swVal != 0x9000 || data == null) {
            byte[] raw = extraBytes(card, "_sv_get_raw");
            if (raw != null) {
                sb.append("  raw response: ").append(AtlasCatalog.hex(raw)).append('\n');
            }
            if (swVal == 0x9000) {
                sb.append("  why unknown: SVGet returned 9000 but no data bytes;\n");
                sb.append("    the frame/profile (P1/P2/Le) may not match this card.\n");
            } else {
                sb.append("  why unknown: the card refused the SVGet.  Common causes:\n");
                sb.append("    - 6985: SV state machine not in the expected state\n");
                sb.append("    - 6A86/6700: this profile needs the other SV frame\n");
                sb.append("    - 6D00: Calypso DF not selected/active on this card\n");
            }
            sb.append("  This needs a physical-card capture (G6 / G7.5).\n\n");
            return;
        }
        AtlasSv.SvGet get = AtlasSv.decodeGet(data, v2, 0x09);
        sb.append("  frame: ").append(v2 ? "v2 (20-byte header)" : "v1 (11-byte header)").append('\n');
        sb.append("  KVC: 0x").append(String.format(Locale.US, "%02X", get.kvc)).append('\n');
        sb.append("  SVTNum: ").append(get.svtNum).append('\n');
        sb.append("  challenge: ").append(AtlasCatalog.hex(get.challenge)).append('\n');
        sb.append("  last-SV: ").append(AtlasCatalog.hex(get.lastSv)).append('\n');
        sb.append("  balance: ").append(AtlasSv.amountToString(get.balance)).append('\n');
        if (get.logs != null && get.logs.length > 0) {
            sb.append("  log bytes: ").append(AtlasCatalog.hex(get.logs, 96)).append('\n');
        }
        if (!get.svLogs.isEmpty()) {
            sb.append("  recent reload/debit log records:\n");
            for (int i = 0; i < get.svLogs.size(); i++) {
                AtlasSv.SvLog log = get.svLogs.get(i);
                sb.append("    [").append(i).append("] ").append(log.kind);
                if (log.truncated) {
                    sb.append(" (truncated: ").append(log.raw.length).append(" of ")
                            .append(log.expectedLength).append(" bytes)");
                }
                sb.append(" raw=").append(AtlasCatalog.hex(log.raw, 64)).append('\n');
                if (log.newSvtNum >= 0) {
                    sb.append("        SVTNum: ").append(log.newSvtNum).append('\n');
                }
                if (log.newBalance != null && log.newBalance.length >= 3) {
                    sb.append("        new balance: ")
                            .append(AtlasSv.amountToString(log.newBalance)).append('\n');
                }
                if (log.amountValue != 0) {
                    sb.append("        amount: ").append(log.amountValue).append('\n');
                }
                if (log.transactionRef != null && log.transactionRef.length > 0) {
                    sb.append("        transaction ref/data: ")
                            .append(log.transactionRefHex()).append(" / ")
                            .append(log.transactionDataHex()).append('\n');
                }
                if (log.oldLastSv != null && log.oldLastSv.length > 0) {
                    sb.append("        old last-SV: ").append(log.oldLastSvHex()).append('\n');
                }
                if (log.check != null && log.check.length > 0) {
                    sb.append("        MAC/check bytes: ").append(log.checkHex()).append('\n');
                }
                for (String note : log.notes) {
                    sb.append("        note: ").append(note).append('\n');
                }
            }
        }
        for (String note : get.notes) {
            sb.append("  note: ").append(note).append('\n');
        }
        sb.append("  SV key: debit key object 0x30 / OID 0x86 (P2=0x09)\n");
        sb.append("  persistent state lives in FabKey (docs/atlas/04 §2); it is\n");
        sb.append("  only visible in a card image, not through SVGet.\n\n");
    }

    private static void appendFileMap(StringBuilder sb, Card card) {
        sb.append("[4] FID / OID / SFI map (files the app reads)\n");
        sb.append("  physical read rule: ").append(AtlasCatalog.readRuleSummary()).append('\n');
        sb.append("  roles: ").append(AtlasCatalog.readRuleDetail()).append('\n');
        sb.append("  (cdm.readrule: SELECT AID A000000291D12404009101, SELECT MF)\n");
        sb.append('\n');
        for (AtlasCatalog.FileInfo f : filesForReport()) {
            sb.append("  ").append(String.format(Locale.US, "0x%04X", f.fid));
            if (f.sfi >= 0) {
                sb.append("  SFI 0x").append(String.format(Locale.US, "%02X", f.sfi));
            } else {
                sb.append("  SFI --");
            }
            sb.append("  ").append(f.name);
            if (f.appReads) sb.append("  [app reads]");
            sb.append('\n');
            if (f.note != null) sb.append("        ").append(f.note).append('\n');
            String present = presentMarker(card, f.fid);
            if (present != null) sb.append("        ").append(present).append('\n');
        }
        sb.append("\n  Short object IDs / OIDs:\n");
        for (int id : AtlasCatalog.keyIds()) {
            sb.append("    ID 0x").append(String.format(Locale.US, "%02X", id))
                    .append(": ").append(AtlasCatalog.describeKeyId(id)).append('\n');
        }
        sb.append("    OID 0x79: ").append(AtlasCatalog.describeOid(0x79)).append('\n');
        sb.append("    OID 0x86: ").append(AtlasCatalog.describeOid(0x86)).append('\n');

        List<String> unknowns = unknownExtraFiles(card);
        if (!unknowns.isEmpty()) {
            sb.append("\n  files present on the card but not in the map:\n");
            for (String u : unknowns) sb.append("    ").append(u).append('\n');
        }
        sb.append('\n');
    }

    private static void appendPersoMapping(StringBuilder sb, Card card) {
        sb.append("[5] Card-profile mapping (hce_card_type_mapping)\n");
        sb.append("  source: Firebase remote config hce_card_type_mapping (20 rows)\n");
        sb.append("  key: (zones, transport_category) -> perso profile\n");
        List<Contract> contracts = card.getContract();
        boolean any = false;
        if (contracts != null) {
            for (int i = 0; i < contracts.size(); i++) {
                Contract c = contracts.get(i);
                String name = c.getProductName();
                if (name == null || name.startsWith("Unknown")) continue;
                any = true;
                String zones = AtlasCatalog.zonesFromProductName(name);
                String category = AtlasCatalog.categoryFromProductName(name);
                sb.append("  Contract ").append(i).append(": \"").append(name).append("\"\n");
                sb.append("    zones (inferred): ").append(zones == null ? "unmapped" : zones).append('\n');
                sb.append("    transport_category (inferred): ")
                        .append(category == null ? "unmapped" : category).append('\n');
                String perso = AtlasCatalog.persoFor(zones, category);
                if (perso != null) {
                    sb.append("    -> perso profile ").append(perso)
                            .append(" (inferred from the product name)\n");
                    sb.append("    confidence: medium; confirm with G4/G6 data.\n");
                } else {
                    sb.append("    -> perso: unmapped\n");
                    sb.append("    why unknown: zones/transport_category are not\n");
                    sb.append("    present in the contract record; this needs the\n");
                    sb.append("    server catalog or G6 phone data.\n");
                }
            }
        }
        if (!any) {
            sb.append("  no known product name -> no zone/category inference.\n");
        }
        sb.append("\n  recovered table:\n");
        for (AtlasCatalog.PersoProfile p : AtlasCatalog.persoProfiles()) {
            sb.append("    ").append(String.format(Locale.US, "%-14s %-10s -> perso %s",
                    p.zones, p.category, p.perso)).append('\n');
        }
        sb.append("  G4: the product name is now resolved operator-first\n");
        sb.append("  ((operator, code) -> global -> ARTM hint); this perso table still\n");
        sb.append("  infers zones/category from that name.  TODO G6: feed the live\n");
        sb.append("  server catalog (zone/price/type) to replace the text inference.\n\n");
    }

    private static void appendApduTrace(StringBuilder sb, Card card) {
        sb.append("[6] APDU trace (read-only)\n");
        String trace = extraString(card, "_apdu_log");
        if (trace == null || trace.isEmpty()) {
            sb.append("  no trace captured (older read, or card type has no ISO-DEP)\n\n");
            return;
        }
        for (String line : trace.split("\n")) {
            sb.append("  ").append(line).append('\n');
        }
        sb.append('\n');
    }

    private static void appendDiagnostics(StringBuilder sb, Card card) {
        sb.append("[7] Why is this unknown?\n");
        List<String> issues = new ArrayList<>();

        List<Contract> contracts = card.getContract();
        if (contracts != null) {
            for (int i = 0; i < contracts.size(); i++) {
                Contract c = contracts.get(i);
                if (c.getDecodeError() != null) {
                    issues.add("contract " + i + ": " + c.getDecodeError()
                            + " (raw: " + c.getRawHex() + ")");
                }
                if (c.getProductCode() == 0) continue;
                AtlasProductMap.Lookup lookup = c.getProductLookup();
                if (lookup.source == AtlasProductMap.Source.UNKNOWN) {
                    issues.add("contract " + i + ": product code 0x"
                            + String.format(Locale.US, "%04X", c.getProductCode())
                            + " is unmapped for lookup operator "
                            + c.getProductOperatorId() + " and globally"
                            + "; legacy operator=" + c.getOperatorId()
                            + "; reason: " + (lookup.detail == null ? "n/a" : lookup.detail)
                            + ". Raw: " + c.getRawHex());
                }
                if (AtlasCatalog.operatorName(c.getProductOperatorId()) == null
                        && c.getProductOperatorId() != 0) {
                    issues.add("contract " + i + ": resolved operator "
                            + c.getProductOperatorId()
                            + " is not in operators.xml; legacy operator="
                            + c.getOperatorId());
                }
                if (c.getRawHex() != null && c.getRawHex().length() < 22) {
                    issues.add("contract " + i + ": raw record is only "
                            + (c.getRawHex().length() / 2) + " bytes; the Spirtech "
                            + "bit layout needs at least 11 bytes");
                }
                AtlasContract.Fields af = c.getAtlasFields();
                if (af != null && af.truncated) {
                    issues.add("contract " + i + ": recovered contract record is "
                            + "truncated; raw bits are kept in the view");
                }
                if (af != null && af.ticketTruncated) {
                    issues.add("contract " + i + ": ticket record is truncated; "
                            + "ticket slot/validity bits are incomplete");
                }
            }
        }

        List<Trip> trips = card.getTrip();
        if (trips != null) {
            for (int i = 0; i < trips.size(); i++) {
                AtlasTrip.Opus ev = trips.get(i).getAtlasTrip();
                if (ev != null && ev.truncated) {
                    issues.add("trip " + i + ": transit record is truncated ("
                            + (ev.raw == null ? 0 : ev.raw.length) + " bytes); raw kept");
                }
            }
        }

        String sw = extraString(card, "_sv_get_sw");
        if (sw != null && parseHex(sw) != 0x9000) {
            issues.add("stored value: SVGet returned SW " + sw
                    + " (" + AtlasCatalog.swName(parseHex(sw)) + "); "
                    + "see the APDU trace for the raw request/response");
        } else if (sw == null) {
            issues.add("stored value: no SVGet probe response; "
                    + "balance/state cannot be shown");
        } else {
            byte[] svData = extraBytes(card, "_sv_get");
            if (svData != null) {
                boolean v2 = "v2".equals(extraString(card, "_sv_get_mode"));
                AtlasSv.SvGet get = AtlasSv.decodeGet(svData, v2, 0x09);
                for (AtlasSv.SvLog log : get.svLogs) {
                    if (log.truncated) {
                        issues.add("stored value: " + log.kind + " log fragment is "
                                + log.raw.length + " of " + log.expectedLength
                                + " expected bytes; raw fragment kept");
                    }
                }
            }
        }

        if (extraBytes(card, "_atr_hist") == null) {
            issues.add("transport: no ATR/ATS captured; the ATLAS historical "
                    + "bytes and FCI tags are unavailable for this read");
        }

        List<String> unknowns = unknownExtraFiles(card);
        for (String u : unknowns) {
            issues.add("file map: " + u);
        }

        byte[] envRaw = extraBytes(card, "_environment");
        if (envRaw == null) envRaw = extraBytes(card, "_readrule_environment");
        if (envRaw != null) {
            AtlasFiles.Environment env = AtlasFiles.decodeEnvironment(envRaw);
            if (env.truncated) {
                issues.add("Environment: record is " + envRaw.length
                        + " bytes; the recovered schema needs 27 bytes for the "
                        + "holder/profile array; raw prefix kept");
            }
        } else {
            issues.add("Environment: no SFI 07 / EF 0x2001 record captured");
        }

        byte[] bclRaw = extraBytes(card, "_bcl");
        if (bclRaw == null) bclRaw = extraBytes(card, "sfi_1E_rec1");
        if (bclRaw != null) {
            AtlasFiles.BestContractList bcl = AtlasFiles.decodeBestContractList(bclRaw);
            if (bcl.truncated) {
                issues.add("BestContractList: truncated at "
                        + bclRaw.length + " bytes; raw kept");
            }
            if (bcl.size != null && bcl.size > 4) {
                issues.add("BestContractList: BestContractSize=" + bcl.size
                        + " exceeds the four recovered schema entries; only 4 decoded");
            }
        } else {
            issues.add("BestContractList: SFI 1E was not captured");
        }

        boolean anyReadRule = false;
        for (String key : card.getExtraData().keySet()) {
            if (key.startsWith("sfi_")) { anyReadRule = true; break; }
        }
        if (!anyReadRule) {
            issues.add("read rule: no SFI-based record was captured; the card may "
                    + "refuse SELECT AID/MF or the SFIs 07/08/1E/09/19/1D/11");
        }

        byte[] aid = firstAid(card);
        if (aid == null) {
            issues.add("application identity: no AID/DF name captured");
        } else if (AtlasCatalog.aidName(aid) == null) {
            issues.add("application identity: AID " + AtlasCatalog.hex(aid)
                    + " is not in the recovered AID map");
        }

        if (issues.isEmpty()) {
            sb.append("  no unresolved fields for this card.\n");
        } else {
            for (String s : issues) sb.append("  - ").append(s).append('\n');
        }
        sb.append("\n  G3/G4: operator-aware product map + explicit unmapped codes.\n");
        sb.append("  G6 (server catalog) and G7.5 (physical-card SV capture) remain\n");
        sb.append("  phone/Keystore-gated.  No product codes are invented in this view.\n");
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static List<AtlasCatalog.FileInfo> filesForReport() {
        List<AtlasCatalog.FileInfo> list = new ArrayList<>();
        // Use the public lookup by probing the known FIDs in a stable order.
        int[] fids = {
                0x3F00, 0x3F02, 0x2000, 0x0002, 0x0003, 0x3F04,
                0x2004, 0x2002, 0x2003, 0x2001, 0x2010, 0x2020,
                0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x202F,
                0x2030, 0x2040, 0x2050, 0x2069, 0x0502, 0x8630,
                0x3C1D, 0x441D, 0x4C1D, 0x541D, 0x5C1D, 0x641D,
                0x6C1D, 0x741D, 0x7C1D, 0x841D, 0x8C1D
        };
        for (int fid : fids) {
            AtlasCatalog.FileInfo f = AtlasCatalog.findFid(fid);
            if (f != null) list.add(f);
        }
        return list;
    }

    private static String presentMarker(Card card, int fid) {
        String key = String.format(Locale.US, "_fci_%04X", fid);
        if (card.getExtraData().containsKey(key)) return "present: SELECT response captured";
        key = String.format(Locale.US, "f%04X", fid);
        if (card.getExtraData().containsKey(key)) return "present: record data captured";
        key = String.format(Locale.US, "contract_%04X", fid);
        if (card.getExtraData().containsKey(key)) return "present: probe record captured";
        key = String.format(Locale.US, "enum_%04X", fid);
        if (card.getExtraData().containsKey(key)) {
            return "present: FCI-first enumeration entry captured";
        }
        return null;
    }

    private static List<String> unknownExtraFiles(Card card) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : card.getExtraData().entrySet()) {
            String key = e.getKey();
            int fid = -1;
            if (key.startsWith("f") && key.length() == 5) {
                fid = parseHex(key.substring(1));
            } else if (key.startsWith("contract_")) {
                String rest = key.substring("contract_".length());
                int us = rest.indexOf("_rec");
                fid = parseHex(us >= 0 ? rest.substring(0, us) : rest);
            }
            if (fid >= 0 && AtlasCatalog.findFid(fid) == null) {
                out.add(String.format(Locale.US,
                        "0x%04X (%d bytes) is not in the known FID map",
                        fid, e.getValue().length));
            }
            if (key.startsWith("sfi_")) {
                String rest = key.substring("sfi_".length());
                int us = rest.indexOf("_rec");
                int sfi = parseHex(us > 0 ? rest.substring(0, us) : rest);
                if (AtlasCatalog.readRuleRole(sfi) == null) {
                    out.add(String.format(Locale.US,
                            "SFI 0x%02X (%d bytes) has no published read-rule role",
                            sfi, e.getValue().length));
                }
            }
        }
        return out;
    }

    private static String firstFci(Card card, String[] keys) {
        for (String key : keys) {
            byte[] v = extraBytes(card, key);
            if (v == null || v.length <= 4) continue;
            int len = v.length;
            if (len >= 2 && (v[len - 2] & 0xFF) == 0x90 && (v[len - 1] & 0xFF) == 0x00) {
                len -= 2; // strip status word before TLV parsing
            }
            if (len <= 2) continue;
            byte[] data = new byte[len];
            System.arraycopy(v, 0, data, 0, len);
            return AtlasCatalog.hex(data);
        }
        return null;
    }

    private static String extraString(Card card, String key) {
        byte[] v = card.getExtraData().get(key);
        return v == null ? null : new String(v, StandardCharsets.UTF_8);
    }

    private static byte[] extraBytes(Card card, String key) {
        return card.getExtraData().get(key);
    }

    private static String hexOf(Card card, String key) {
        byte[] v = card.getExtraData().get(key);
        return v == null ? null : AtlasCatalog.hex(v);
    }

    private static int parseHex(String s) {
        try {
            return Integer.parseInt(s, 16);
        } catch (Exception e) {
            return -1;
        }
    }

    private static byte[][] readMifarePages(String rawXml) {
        if (rawXml == null || !rawXml.contains("<Mifare>")) return null;
        Matcher m = MIFARE_PAGE.matcher(rawXml);
        int max = 15;
        while (m.find()) {
            try {
                max = Math.max(max, Integer.parseInt(m.group(1)));
            } catch (NumberFormatException ignored) {
            }
        }
        byte[][] pages = new byte[max + 1][4];
        m.reset();
        while (m.find()) {
            try {
                int idx = Integer.parseInt(m.group(1));
                if (idx >= 0 && idx < pages.length) {
                    pages[idx] = Utils.HexStringToByteArray(m.group(2));
                }
            } catch (Exception ignored) {
            }
        }
        return pages;
    }
}
