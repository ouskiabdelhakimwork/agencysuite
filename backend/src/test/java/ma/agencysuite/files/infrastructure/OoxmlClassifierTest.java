package ma.agencysuite.files.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import ma.agencysuite.files.FileSamples;
import org.junit.jupiter.api.Test;

/**
 * Classificateur des documents Office Open XML : types reconnus, refus des macros et des archives, et surtout ses
 * bornes de securite (partie lue, nombre d'entrees, taille decompressee, bombe zip) et sa protection XXE (aucune DTD,
 * aucune entite externe, aucune ressource externe jamais chargee). Tout est construit en memoire.
 */
class OoxmlClassifierTest {

    private static final String WORD_MAIN = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
    private static final String TYPES_NS = "http://schemas.openxmlformats.org/package/2006/content-types";

    private final OoxmlClassifier classifier = new OoxmlClassifier();

    /**
     * Une entree de zip a fabriquer ; {@code zeroTail} octets nuls sont ajoutes apres {@code content}, ecrits par blocs
     * (une bombe de 200 Mio ne doit jamais exister d'un bloc en memoire).
     */
    private record Entry(String name, byte[] content, boolean stored, long zeroTail) {
        static Entry deflated(String name, byte[] content) {
            return new Entry(name, content, false, 0);
        }

        static Entry stored(String name, byte[] content) {
            return new Entry(name, content, true, 0);
        }

        /** Entree compressee qui se decompresse en {@code content} suivi de {@code zeroTail} zeros. */
        static Entry bomb(String name, byte[] content, long zeroTail) {
            return new Entry(name, content, false, zeroTail);
        }
    }

    // ---- types reconnus

    @Test
    void aWordDocumentWithoutMacrosIsADocx() {
        assertThat(classifier.classify(FileSamples.docx())).isEqualTo(OoxmlClassifier.DOCX);
    }

    @Test
    void anExcelWorkbookWithoutMacrosIsAnXlsx() {
        assertThat(classifier.classify(FileSamples.xlsx())).isEqualTo(OoxmlClassifier.XLSX);
    }

    @Test
    void aWordDocumentWithMacrosIsADocm() {
        assertThat(classifier.classify(FileSamples.docm())).isEqualTo(OoxmlClassifier.DOCM);
    }

    @Test
    void anExcelWorkbookWithMacrosIsAnXlsm() {
        assertThat(classifier.classify(FileSamples.xlsm())).isEqualTo(OoxmlClassifier.XLSM);
    }

    @Test
    void aDocumentDeclaringAVbaProjectIsRefusedAsMacroEvenUnderADocxMainPart() {
        assertThat(classifier.classify(FileSamples.docxDeclaringVba())).isEqualTo(OoxmlClassifier.VBA_PROJECT);
    }

    @Test
    void anOrdinaryZipArchiveIsNotAnOfficeDocument() {
        assertThat(classifier.classify(FileSamples.plainZip())).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void anOtherOfficeFormatIsNotRecognized() {
        assertThat(classifier.classify(FileSamples.pptx())).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void aWordAndAnExcelMainPartTogetherAreAmbiguousAndRefused() {
        byte[] types = contentTypes("<Override PartName=\"/word/document.xml\" ContentType=\"" + WORD_MAIN + "\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument"
                + ".spreadsheetml.sheet.main+xml\"/>");

        assertThat(classifier.classify(zip(Entry.deflated("[Content_Types].xml", types)))).isEqualTo(
                OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void aContentTypesFileWithoutAMainPartIsRefused() {
        byte[] types = contentTypes("<Default Extension=\"png\" ContentType=\"image/png\"/>");

        assertThat(classifier.classify(zip(Entry.deflated("[Content_Types].xml", types)))).isEqualTo(
                OoxmlClassifier.GENERIC_ZIP);
    }

    // ---- ou se trouve [Content_Types].xml

    @Test
    void contentTypesAfterAFewEntriesInsideTheReadPartIsStillRead() {
        byte[] bytes = zip(Entry.deflated("docProps/app.xml", "<a/>".getBytes(StandardCharsets.UTF_8)),
                Entry.deflated("_rels/.rels", "<r/>".getBytes(StandardCharsets.UTF_8)),
                Entry.deflated("[Content_Types].xml", docxTypes()));

        assertThat(classifier.classify(bytes)).isEqualTo(OoxmlClassifier.DOCX);
    }

    @Test
    void contentTypesBeyondTheReadPartIsRefused() {
        // Deux entrees non compressees de 200 Kio : [Content_Types].xml commence apres les 256 Kio lus
        byte[] bytes = zip(Entry.stored("a.bin", FileSamples.padded(new byte[0], 200 * 1024)),
                Entry.stored("b.bin", FileSamples.padded(new byte[0], 200 * 1024)),
                Entry.deflated("[Content_Types].xml", docxTypes()));

        assertThat(bytes.length).isGreaterThan(OoxmlClassifier.MAX_PREFIX_BYTES);
        assertThat(classifier.classify(bytes)).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void anArchiveWithoutContentTypesIsRefused() {
        assertThat(classifier.classify(zip(Entry.deflated("word/document.xml",
                "<document/>".getBytes(StandardCharsets.UTF_8))))).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
    }

    // ---- nombre d'entrees

    @Test
    void theLastAllowedEntryIsStillRead() {
        List<Entry> entries = new ArrayList<>();
        for (int i = 1; i < OoxmlClassifier.MAX_ENTRIES; i++) {
            entries.add(Entry.deflated("part" + i + ".xml", "<p/>".getBytes(StandardCharsets.UTF_8)));
        }
        entries.add(Entry.deflated("[Content_Types].xml", docxTypes()));

        assertThat(classifier.classify(zip(entries.toArray(Entry[]::new)))).isEqualTo(OoxmlClassifier.DOCX);
    }

    @Test
    void oneEntryBeyondTheLimitIsRefused() {
        List<Entry> entries = new ArrayList<>();
        for (int i = 1; i <= OoxmlClassifier.MAX_ENTRIES; i++) {
            entries.add(Entry.deflated("part" + i + ".xml", "<p/>".getBytes(StandardCharsets.UTF_8)));
        }
        entries.add(Entry.deflated("[Content_Types].xml", docxTypes()));

        assertThat(classifier.classify(zip(entries.toArray(Entry[]::new)))).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
    }

    // ---- bombes zip

    @Test
    void aZipBombBeforeContentTypesIsRefusedFastWithoutInflatingIt() {
        // 200 Mio de zeros : environ 200 Kio une fois compresses, donc DANS la partie lue ; decompresses, ils depassent
        // de loin la borne d'une entree. La decompression doit s'arreter a la borne.
        byte[] bomb = zip(Entry.bomb("bomb.bin", new byte[0], 200L * 1024 * 1024),
                Entry.deflated("[Content_Types].xml", docxTypes()));

        long start = System.nanoTime();
        String type = classifier.classify(bomb);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(bomb.length).as("la bombe compressee tient dans la partie lue").isLessThan(
                OoxmlClassifier.MAX_PREFIX_BYTES);
        assertThat(type).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
        assertThat(elapsed).as("borne de decompression").isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void aBombDisguisedAsContentTypesIsRefused() {
        // Un [Content_Types].xml valide au debut, suivi de 100 Mio de blancs : decompresse, il depasse la borne
        byte[] bomb = zip(Entry.bomb("[Content_Types].xml", docxTypes(), 100L * 1024 * 1024));

        assertThat(classifier.classify(bomb)).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void anEntryJustUnderTheDecompressedLimitIsRead() {
        // [Content_Types].xml valide, avec un long commentaire pour approcher la borne, sans la depasser
        byte[] padding = (" ".repeat(OoxmlClassifier.MAX_ENTRY_BYTES - docxTypes().length - 16)).getBytes(
                StandardCharsets.UTF_8);
        byte[] xml = concat(docxTypes(), padding);

        assertThat(xml.length).isLessThan(OoxmlClassifier.MAX_ENTRY_BYTES);
        assertThat(classifier.classify(zip(Entry.deflated("[Content_Types].xml", xml)))).isEqualTo(
                OoxmlClassifier.DOCX);
    }

    // ---- XML pieges (XXE)

    @Test
    void aDoctypeWithAnExternalFileEntityIsRefused() {
        byte[] xml = ("<?xml version=\"1.0\"?><!DOCTYPE Types [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                + "<Types xmlns=\"" + TYPES_NS + "\"><Override PartName=\"/word/document.xml\" ContentType=\""
                + WORD_MAIN + "\"/><Default Extension=\"x\" ContentType=\"&xxe;\"/></Types>")
                .getBytes(StandardCharsets.UTF_8);

        assertThat(classifier.classify(zip(Entry.deflated("[Content_Types].xml", xml)))).isEqualTo(
                OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void aBillionLaughsDocumentIsRefusedFast() {
        StringBuilder dtd = new StringBuilder("<!ENTITY a0 \"lol\">");
        for (int i = 1; i <= 9; i++) {
            String previous = "&a" + (i - 1) + ";";
            dtd.append("<!ENTITY a").append(i).append(" \"").append(previous.repeat(10)).append("\">");
        }
        byte[] xml = ("<?xml version=\"1.0\"?><!DOCTYPE Types [" + dtd + "]><Types xmlns=\"" + TYPES_NS
                + "\"><Default Extension=\"x\" ContentType=\"&a9;\"/></Types>").getBytes(StandardCharsets.UTF_8);

        long start = System.nanoTime();
        String type = classifier.classify(zip(Entry.deflated("[Content_Types].xml", xml)));

        assertThat(type).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void anExternalDtdIsNeverFetched() throws Exception {
        try (ServerSocket evil = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            AtomicInteger connections = new AtomicInteger();
            Thread listener = Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        try (Socket socket = evil.accept()) {
                            connections.incrementAndGet();
                        }
                    }
                } catch (IOException closed) {
                    // le serveur est ferme a la fin du test
                }
            });
            byte[] xml = ("<?xml version=\"1.0\"?><!DOCTYPE Types SYSTEM \"http://127.0.0.1:" + evil.getLocalPort()
                    + "/evil.dtd\"><Types xmlns=\"" + TYPES_NS + "\"><Override PartName=\"/word/document.xml\" "
                    + "ContentType=\"" + WORD_MAIN + "\"/></Types>").getBytes(StandardCharsets.UTF_8);

            String type = classifier.classify(zip(Entry.deflated("[Content_Types].xml", xml)));
            Thread.sleep(500);

            assertThat(type).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
            assertThat(connections.get()).as("connexions recues par le faux serveur de DTD").isZero();
            listener.interrupt();
        }
    }

    @Test
    void aParameterEntityPointingToAnExternalResourceIsNeverFetched() throws Exception {
        try (ServerSocket evil = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            AtomicInteger connections = new AtomicInteger();
            Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        try (Socket socket = evil.accept()) {
                            connections.incrementAndGet();
                        }
                    }
                } catch (IOException closed) {
                    // ferme a la fin du test
                }
            });
            byte[] xml = ("<?xml version=\"1.0\"?><!DOCTYPE Types [<!ENTITY % remote SYSTEM \"http://127.0.0.1:"
                    + evil.getLocalPort() + "/x.dtd\">%remote;]><Types xmlns=\"" + TYPES_NS + "\"/>")
                    .getBytes(StandardCharsets.UTF_8);

            String type = classifier.classify(zip(Entry.deflated("[Content_Types].xml", xml)));
            Thread.sleep(500);

            assertThat(type).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
            assertThat(connections.get()).isZero();
        }
    }

    // ---- contenus mal formes : jamais d'exception

    @Test
    void malformedXmlIsRefused() {
        assertThat(classifier.classify(zip(Entry.deflated("[Content_Types].xml",
                "<Types xmlns=\"x\"><Override".getBytes(StandardCharsets.UTF_8))))).isEqualTo(
                OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void aWrongRootElementOrNamespaceIsRefused() {
        assertThat(classifier.classify(zip(Entry.deflated("[Content_Types].xml",
                "<Other xmlns=\"x\"/>".getBytes(StandardCharsets.UTF_8))))).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
        assertThat(classifier.classify(zip(Entry.deflated("[Content_Types].xml",
                ("<Types><Override PartName=\"/word/document.xml\" ContentType=\"" + WORD_MAIN + "\"/></Types>")
                        .getBytes(StandardCharsets.UTF_8))))).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void garbageTruncatedAndEmptyContentsAreRefusedWithoutException() {
        byte[] valid = FileSamples.docx();

        assertThat(classifier.classify(new byte[0])).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
        assertThat(classifier.classify(FileSamples.padded(new byte[0], 5000))).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
        assertThat(classifier.classify(java.util.Arrays.copyOf(valid, 40))).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
        assertThat(classifier.classify(FileSamples.pdf())).isEqualTo(OoxmlClassifier.GENERIC_ZIP);
    }

    @Test
    void onlyThePartReadIsExaminedEvenForAHugeInput() {
        // Un docx valide suivi de beaucoup d'octets : seuls les 256 premiers Kio comptent
        byte[] big = FileSamples.docx(2 * 1024 * 1024);

        assertThat(big.length).isGreaterThan(OoxmlClassifier.MAX_PREFIX_BYTES);
        assertThat(classifier.classify(big)).isEqualTo(OoxmlClassifier.DOCX);
    }

    // ---- construction

    private static byte[] docxTypes() {
        return contentTypes("<Override PartName=\"/word/document.xml\" ContentType=\"" + WORD_MAIN + "\"/>");
    }

    private static byte[] contentTypes(String declarations) {
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"" + TYPES_NS + "\">"
                + declarations + "</Types>").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] zip(Entry... entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Entry entry : entries) {
                ZipEntry zipEntry = new ZipEntry(entry.name());
                if (entry.stored()) {
                    zipEntry.setMethod(ZipEntry.STORED);
                    zipEntry.setSize(entry.content().length);
                    zipEntry.setCompressedSize(entry.content().length);
                    CRC32 crc = new CRC32();
                    crc.update(entry.content());
                    zipEntry.setCrc(crc.getValue());
                }
                zip.putNextEntry(zipEntry);
                zip.write(entry.content());
                byte[] block = new byte[1024 * 1024];
                for (long left = entry.zeroTail(); left > 0; left -= block.length) {
                    zip.write(block, 0, (int) Math.min(block.length, left));
                }
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] out = new byte[first.length + second.length];
        System.arraycopy(first, 0, out, 0, first.length);
        System.arraycopy(second, 0, out, first.length, second.length);
        return out;
    }
}
