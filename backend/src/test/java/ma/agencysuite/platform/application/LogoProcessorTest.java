package ma.agencysuite.platform.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import ma.agencysuite.platform.LogoImages;
import ma.agencysuite.platform.application.BrandingException.LengthRequired;
import ma.agencysuite.platform.application.BrandingException.LogoDimensionsRejected;
import ma.agencysuite.platform.application.BrandingException.LogoTooLarge;
import ma.agencysuite.platform.application.BrandingException.LogoTypeRejected;
import ma.agencysuite.platform.application.BrandingException.LogoUnreadable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Traitement du logo (US-108, plan du lot 4, section 4) sans Spring : toutes les images sont construites en mémoire
 * ({@link LogoImages}), aucune n'est écrite sur disque.
 */
class LogoProcessorTest {

    /** Blocs qu'un PNG produit par le serveur peut contenir : aucun bloc de métadonnées. */
    private static final List<String> ALLOWED_CHUNKS = List.of("IHDR", "PLTE", "tRNS", "IDAT", "IEND");

    private final LogoProcessor processor = new LogoProcessor();

    private byte[] process(byte[] content) throws IOException {
        return processor.process(new ByteArrayInputStream(content), content.length);
    }

    // ---- types

    @Test
    void acceptsAPng() throws IOException {
        byte[] result = process(LogoImages.png(200, 100, false));

        assertThat(LogoImages.startsWithPngSignature(result)).isTrue();
        BufferedImage image = LogoImages.decode(result);
        assertThat(image.getWidth()).isEqualTo(200);
        assertThat(image.getHeight()).isEqualTo(100);
    }

    @Test
    void acceptsAJpegAndRewritesItAsAPng() throws IOException {
        byte[] result = process(LogoImages.jpeg(300, 150));

        assertThat(LogoImages.startsWithPngSignature(result)).isTrue();
        assertThat(LogoImages.decode(result).getWidth()).isEqualTo(300);
    }

    @Test
    void refusesAnSvg() {
        assertThatThrownBy(() -> process(LogoImages.svg())).isInstanceOf(LogoTypeRejected.class);
    }

    @Test
    void refusesATextPretendingToBeAPng() {
        assertThatThrownBy(() -> process(LogoImages.fakePng())).isInstanceOf(LogoTypeRejected.class);
    }

    @Test
    void refusesAGif() {
        assertThatThrownBy(() -> process(LogoImages.gif())).isInstanceOf(LogoTypeRejected.class);
    }

    @Test
    void refusesAnEmptyBody() {
        assertThatThrownBy(() -> process(new byte[0])).isInstanceOf(LogoTypeRejected.class);
    }

    // ---- taille du corps

    @Test
    void refusesAnAnnouncedSizeOverOneMibWithoutReadingTheBody() {
        InputStream mustNotBeRead = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("Le corps ne doit pas être lu");
            }
        };

        assertThatThrownBy(() -> processor.process(mustNotBeRead, LogoProcessor.MAX_BODY_BYTES + 1L))
                .isInstanceOfSatisfying(LogoTooLarge.class,
                        e -> assertThat(e.getMaxBytes()).isEqualTo(1024 * 1024));
    }

    @Test
    void acceptsABodyOfExactlyOneMibAsFarAsSizeIsConcerned() {
        // 1 Mio de zéros : la taille passe, le type est refusé ensuite (pas une image)
        byte[] oneMib = new byte[LogoProcessor.MAX_BODY_BYTES];

        assertThatThrownBy(() -> process(oneMib)).isInstanceOf(LogoTypeRejected.class);
    }

    @Test
    void refusesABodyLongerThanAnnounced() {
        byte[] content = LogoImages.png(100, 100, false);

        assertThatThrownBy(() -> processor.process(new ByteArrayInputStream(content), content.length - 10L))
                .isInstanceOf(LogoTooLarge.class);
    }

    @Test
    void requiresAnnouncedLength() {
        byte[] content = LogoImages.png(100, 100, false);

        assertThatThrownBy(() -> processor.process(new ByteArrayInputStream(content), -1))
                .isInstanceOf(LengthRequired.class);
    }

    // ---- dimensions

    @ParameterizedTest(name = "{0} x {1} est refusé")
    @CsvSource({"63,64", "64,63", "10,10", "4097,64", "64,4097"})
    void refusesDimensionsOutsideTheBounds(int width, int height) {
        byte[] content = LogoImages.png(width, height, false);

        assertThatThrownBy(() -> process(content)).isInstanceOf(LogoDimensionsRejected.class);
    }

    @ParameterizedTest(name = "{0} x {1} est accepté")
    @CsvSource({"64,64", "64,200", "4096,64", "64,4096"})
    void acceptsDimensionsOnTheBounds(int width, int height) throws IOException {
        byte[] result = process(LogoImages.png(width, height, false));

        BufferedImage image = LogoImages.decode(result);
        assertThat(Math.max(image.getWidth(), image.getHeight())).isLessThanOrEqualTo(LogoProcessor.TARGET_SIDE);
        assertThat(Math.min(image.getWidth(), image.getHeight())).isPositive();
    }

    /**
     * Un PNG dont l'en-tête annonce 5 000 x 5 000 mais dont les données sont illisibles : s'il était décodé, l'erreur
     * serait « illisible » ; elle est « dimensions refusées », donc l'image n'a jamais été décodée.
     */
    @Test
    void refusesTheDimensionsReadFromTheHeaderBeforeAnyDecoding() {
        byte[] trap = LogoImages.pngClaiming(5000, 5000);

        assertThatThrownBy(() -> process(trap)).isInstanceOf(LogoDimensionsRejected.class);
    }

    @Test
    void refusesAnImageWhoseDataCannotBeDecoded() {
        byte[] unreadable = LogoImages.pngClaiming(200, 200);

        assertThatThrownBy(() -> process(unreadable)).isInstanceOf(LogoUnreadable.class);
    }

    @ParameterizedTest(name = "JPEG CMYK/YCCK de transformation {0} refusé")
    @ValueSource(ints = {0, 2})
    void refusesACmykJpegWithAClearErrorNotAnInternalOne(int adobeTransform) {
        byte[] cmyk = LogoImages.cmykJpegWithAdobeMarker(128, 128, adobeTransform);

        assertThatThrownBy(() -> process(cmyk)).isInstanceOf(LogoUnreadable.class);
    }

    @Test
    void refusesAFourChannelJpegOfAnUnknownColourSpace() {
        byte[] fourChannels = LogoImages.cmykJpeg(128, 128);

        assertThatThrownBy(() -> process(fourChannels)).isInstanceOf(LogoUnreadable.class);
    }

    // ---- réduction

    @Test
    void reducesALargePngToWithin512KeepingTheProportions() throws IOException {
        BufferedImage image = LogoImages.decode(process(LogoImages.png(2000, 1000, false)));

        assertThat(image.getWidth()).isEqualTo(512);
        assertThat(image.getHeight()).isEqualTo(256);
    }

    @Test
    void reducesATallImageOnItsHeight() throws IOException {
        BufferedImage image = LogoImages.decode(process(LogoImages.png(600, 1200, false)));

        assertThat(image.getHeight()).isEqualTo(512);
        assertThat(image.getWidth()).isEqualTo(256);
    }

    @Test
    void reducesAJustTooLargeSquare() throws IOException {
        BufferedImage image = LogoImages.decode(process(LogoImages.png(513, 513, false)));

        assertThat(image.getWidth()).isEqualTo(512);
        assertThat(image.getHeight()).isEqualTo(512);
    }

    @Test
    void doesNotEnlargeASmallImage() throws IOException {
        BufferedImage image = LogoImages.decode(process(LogoImages.png(100, 80, false)));

        assertThat(image.getWidth()).isEqualTo(100);
        assertThat(image.getHeight()).isEqualTo(80);
    }

    @Test
    void leavesAnImageOf512Untouched() throws IOException {
        BufferedImage image = LogoImages.decode(process(LogoImages.png(512, 512, false)));

        assertThat(image.getWidth()).isEqualTo(512);
        assertThat(image.getHeight()).isEqualTo(512);
    }

    @Test
    void keepsTheTransparencyOfAPng() throws IOException {
        BufferedImage opaque = LogoImages.decode(process(LogoImages.png(200, 200, false)));
        BufferedImage transparent = LogoImages.decode(process(LogoImages.png(200, 200, true)));

        assertThat(opaque.getColorModel().hasAlpha()).isFalse();
        assertThat(transparent.getColorModel().hasAlpha()).isTrue();
        assertThat(transparent.getRGB(2, 2) >>> 24).as("alpha du coin transparent").isZero();
        assertThat(transparent.getRGB(150, 150) >>> 24).as("alpha du reste de l'image").isEqualTo(255);
    }

    @Test
    void keepsTheTransparencyWhenReducing() throws IOException {
        BufferedImage image = LogoImages.decode(process(LogoImages.png(1600, 1600, true)));

        assertThat(image.getWidth()).isEqualTo(512);
        assertThat(image.getColorModel().hasAlpha()).isTrue();
        assertThat(image.getRGB(0, 0) >>> 24).as("coin transparent").isZero();
        assertThat(image.getRGB(400, 400) >>> 24).as("reste opaque").isEqualTo(255);
    }

    // ---- métadonnées

    @Test
    void theProducedPngHasNoMetadataChunk() throws IOException {
        byte[] result = process(LogoImages.png(300, 300, false));

        assertThat(LogoImages.chunkTypes(result)).isSubsetOf(ALLOWED_CHUNKS);
    }

    @Test
    void textChunksOfAnInputPngDoNotSurvive() throws IOException {
        byte[] input = LogoImages.pngWithText(200, 200, "Comment", "MARQUE-TEXTE-FICTIVE");
        assertThat(LogoImages.chunkTypes(input)).as("l'entrée porte bien un bloc tEXt").contains("tEXt");
        assertThat(LogoImages.contains(input, "MARQUE-TEXTE-FICTIVE")).isTrue();

        byte[] result = process(input);

        assertThat(LogoImages.chunkTypes(result)).isSubsetOf(ALLOWED_CHUNKS).doesNotContain("tEXt", "iTXt", "zTXt",
                "eXIf");
        assertThat(LogoImages.contains(result, "MARQUE-TEXTE-FICTIVE")).isFalse();
    }

    @Test
    void exifAndCommentSegmentsOfAnInputJpegDoNotSurvive() throws IOException {
        byte[] input = LogoImages.jpegWithMetadata(200, 200, "MARQUE-EXIF-FICTIVE");
        assertThat(LogoImages.contains(input, "MARQUE-EXIF-FICTIVE")).as("l'entrée porte la marque").isTrue();

        byte[] result = process(input);

        assertThat(LogoImages.startsWithPngSignature(result)).isTrue();
        assertThat(LogoImages.chunkTypes(result)).isSubsetOf(ALLOWED_CHUNKS);
        assertThat(LogoImages.contains(result, "MARQUE-EXIF-FICTIVE")).isFalse();
    }
}
