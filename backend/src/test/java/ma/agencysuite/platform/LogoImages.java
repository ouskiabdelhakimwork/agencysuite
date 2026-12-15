package ma.agencysuite.platform;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Images de test du logo (US-108), <b>construites en mémoire</b> : jamais écrites sur disque (les flux ImageIO sont des
 * flux en mémoire, pas de fichier de cache), jamais versionnées comme fichiers, aucun vrai logo. Dégradés fictifs.
 */
public final class LogoImages {

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};

    private LogoImages() {
    }

    /** Image fictive : dégradé de couleurs, avec un coin transparent si {@code alpha}. */
    public static BufferedImage image(int width, int height, boolean alpha) {
        BufferedImage image = new BufferedImage(width, height,
                alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = (int) (255.0 * x / Math.max(1, width - 1));
                int g = (int) (255.0 * y / Math.max(1, height - 1));
                image.setRGB(x, y, new Color(r, g, 128, 255).getRGB());
            }
        }
        if (alpha) {
            Graphics2D graphics = image.createGraphics();
            graphics.setComposite(java.awt.AlphaComposite.Clear);
            graphics.fillRect(0, 0, Math.min(8, width), Math.min(8, height));
            graphics.dispose();
        }
        return image;
    }

    public static byte[] png(int width, int height, boolean alpha) {
        return encode(image(width, height, alpha), "png");
    }

    /** PNG avec un bloc tEXt : la marque doit disparaître du logo enregistré. */
    public static byte[] pngWithText(int width, int height, String keyword, String value) {
        BufferedImage image = image(width, height, false);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("png").next();
        try {
            ImageWriteParam param = writer.getDefaultWriteParam();
            IIOMetadata metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image),
                    param);
            IIOMetadataNode entry = new IIOMetadataNode("tEXtEntry");
            entry.setAttribute("keyword", keyword);
            entry.setAttribute("value", value);
            IIOMetadataNode text = new IIOMetadataNode("tEXt");
            text.appendChild(entry);
            IIOMetadataNode root = new IIOMetadataNode("javax_imageio_png_1.0");
            root.appendChild(text);
            metadata.mergeTree("javax_imageio_png_1.0", root);
            return write(writer, new IIOImage(image, null, metadata), param);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] jpeg(int width, int height) {
        return encode(image(width, height, false), "jpeg");
    }

    /** JPEG avec un segment EXIF (APP1) et un commentaire (COM) contenant la marque, insérés après le début du flux. */
    public static byte[] jpegWithMetadata(int width, int height, String marker) {
        byte[] jpeg = jpeg(width, height);
        byte[] exif = segment(0xE1, concat("Exif\0\0".getBytes(StandardCharsets.ISO_8859_1),
                marker.getBytes(StandardCharsets.UTF_8)));
        byte[] comment = segment(0xFE, marker.getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2); // FF D8
        out.writeBytes(exif);
        out.writeBytes(comment);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /**
     * JPEG CMYK ou YCCK comme en produisent les logiciels d'impression : quatre composantes et un marqueur Adobe (APP14),
     * {@code transform} 0 pour CMYK, 2 pour YCCK. Java refuse de le relire (« Unsupported Image Type »).
     */
    public static byte[] cmykJpegWithAdobeMarker(int width, int height, int transform) {
        byte[] jpeg = cmykJpeg(width, height);
        byte[] adobe = segment(0xEE, new byte[] {'A', 'd', 'o', 'b', 'e', 0, 100, 0, 0, 0, 0, (byte) transform});
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2); // FF D8
        out.writeBytes(adobe);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /**
     * JPEG à quatre bandes sans marqueur Adobe, tel que Java l'écrit : Java le relit comme quatre canaux d'un espace
     * inconnu. Le serveur le refuse aussi (seuls RVB et gris sont pris en charge).
     */
    public static byte[] cmykJpeg(int width, int height) {
        WritableRaster raster = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, width, height, 4, null);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                raster.setPixel(x, y, new int[] {x % 256, y % 256, 64, 0});
            }
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try {
            return write(writer, new IIOImage(raster, null, null), writer.getDefaultWriteParam());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Faux PNG de quelques dizaines d'octets dont l'en-tête annonce {@code width} x {@code height} et dont les
     * données d'image sont illisibles : s'il était décodé, l'erreur serait « illisible », pas « dimensions ».
     */
    public static byte[] pngClaiming(int width, int height) {
        ByteBuffer header = ByteBuffer.allocate(13);
        header.putInt(width).putInt(height).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(PNG_SIGNATURE);
        chunk(out, "IHDR", header.array());
        chunk(out, "IDAT", new byte[] {1, 2, 3, 4, 5, 6, 7, 8});
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    public static byte[] svg() {
        return ("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"128\" height=\"128\">"
                + "<rect width=\"128\" height=\"128\" fill=\"#1F5FAD\"/></svg>").getBytes(StandardCharsets.UTF_8);
    }

    /** Du texte qui se fait passer pour un PNG par son nom, sans en avoir le contenu. */
    public static byte[] fakePng() {
        return "Ceci n'est pas une image PNG, juste du texte.".getBytes(StandardCharsets.UTF_8);
    }

    /** En-tête GIF suivi de remplissage : reconnu comme GIF sur le contenu. */
    public static byte[] gif() {
        byte[] header = "GIF89a".getBytes(StandardCharsets.US_ASCII);
        byte[] body = new byte[64];
        body[0] = 0x40; // largeur 64
        body[2] = 0x40; // hauteur 64
        return concat(header, body);
    }

    /** Types des blocs d'un PNG, dans l'ordre. */
    public static List<String> chunkTypes(byte[] png) {
        List<String> types = new ArrayList<>();
        int position = PNG_SIGNATURE.length;
        while (position + 8 <= png.length) {
            int length = ByteBuffer.wrap(png, position, 4).getInt();
            types.add(new String(png, position + 4, 4, StandardCharsets.US_ASCII));
            position += 12 + length;
        }
        return types;
    }

    /** Décode un PNG produit par le serveur. */
    public static BufferedImage decode(byte[] png) {
        ImageReader reader = ImageIO.getImageReadersByFormatName("png").next();
        try (MemoryCacheImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
            reader.setInput(in, true, false);
            return reader.read(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            reader.dispose();
        }
    }

    public static boolean startsWithPngSignature(byte[] content) {
        if (content.length < PNG_SIGNATURE.length) {
            return false;
        }
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (content[i] != PNG_SIGNATURE[i]) {
                return false;
            }
        }
        return true;
    }

    public static boolean contains(byte[] content, String text) {
        return indexOf(content, text.getBytes(StandardCharsets.UTF_8)) >= 0;
    }

    private static byte[] encode(BufferedImage image, String format) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName(format).next();
        try {
            return write(writer, new IIOImage(image, null, null), writer.getDefaultWriteParam());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] write(ImageWriter writer, IIOImage image, ImageWriteParam param) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(null, image, param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    private static byte[] segment(int marker, byte[] payload) {
        ByteBuffer buffer = ByteBuffer.allocate(4 + payload.length);
        buffer.put((byte) 0xFF).put((byte) marker).putShort((short) (payload.length + 2)).put(payload);
        return buffer.array();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(typeBytes);
        out.writeBytes(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] all = new byte[first.length + second.length];
        System.arraycopy(first, 0, all, 0, first.length);
        System.arraycopy(second, 0, all, first.length, second.length);
        return all;
    }

    private static int indexOf(byte[] content, byte[] needle) {
        outer:
        for (int i = 0; i <= content.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (content[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
