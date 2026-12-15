package ma.agencysuite.platform.application;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import ma.agencysuite.platform.application.BrandingException.LengthRequired;
import ma.agencysuite.platform.application.BrandingException.LogoDimensionsRejected;
import ma.agencysuite.platform.application.BrandingException.LogoTooLarge;
import ma.agencysuite.platform.application.BrandingException.LogoTypeRejected;
import ma.agencysuite.platform.application.BrandingException.LogoUnreadable;
import org.apache.tika.Tika;
import org.springframework.stereotype.Component;

/**
 * Transforme le corps d'un dépôt de logo en PNG propre (US-108, plan du lot 4, section 4). Tout se passe <b>en mémoire</b> :
 * le corps est lu dans un tableau borné à 1 Mio, les flux ImageIO sont des flux en mémoire (jamais de cache sur disque,
 * jamais de fichier temporaire), et l'image n'est jamais écrite en clair. Dans l'ordre :
 * <ol>
 *   <li>taille annoncée obligatoire et d'au plus 1 Mio (413 au-delà, sans lire le corps) ;</li>
 *   <li>type reconnu <b>sur le contenu</b> (Tika, appelé directement : la détection de {@code files} n'est pas
 *       utilisable depuis {@code platform}, dette assumée) : PNG ou JPEG seulement ;</li>
 *   <li>dimensions lues dans l'en-tête, <b>avant le décodage</b> : de 64 à 4 096 pixels de côté ;</li>
 *   <li>décodage ; une image que Java ne sait pas lire (JPEG CMYK...) est refusée, jamais une erreur 500 ;</li>
 *   <li>réduction dans un cadre de 512 x 512 en gardant les proportions, sans agrandir ; transparence conservée ;</li>
 *   <li>réécriture en PNG, sans aucune métadonnée (le décodage puis le réenregistrement neutralisent le contenu).</li>
 * </ol>
 * Pas d'antivirus : le contenu d'origine n'est jamais conservé.
 */
@Component
public class LogoProcessor {

    /** Taille maximale du corps reçu : 1 Mio. */
    public static final int MAX_BODY_BYTES = 1024 * 1024;
    public static final int MIN_SIDE = 64;
    public static final int MAX_SIDE = 4096;
    /** Cadre du logo enregistré : 512 x 512 pixels. */
    public static final int TARGET_SIDE = 512;

    private static final Set<String> ACCEPTED_TYPES = Set.of("image/png", "image/jpeg");

    /** Tika est sûr pour un usage concurrent ; ses tables sont chargées une fois. */
    private static final Tika TIKA = new Tika();

    /**
     * @param body flux du corps de la requête, que l'appelant ferme
     * @param declaredLength taille annoncée ({@code Content-Length}), négative si absente
     * @return le PNG à chiffrer et à enregistrer
     * @throws BrandingException refus métier (taille, type, dimensions, image illisible)
     * @throws IOException si la lecture du corps de la requête échoue
     */
    public byte[] process(InputStream body, long declaredLength) throws IOException {
        if (declaredLength < 0) {
            throw new LengthRequired();
        }
        if (declaredLength > MAX_BODY_BYTES) {
            throw new LogoTooLarge(MAX_BODY_BYTES);
        }
        byte[] content = body.readNBytes((int) declaredLength);
        if (body.read() != -1) {
            // Un client qui annonce moins qu'il n'envoie : jamais plus que la taille annoncée n'est traité
            throw new LogoTooLarge(MAX_BODY_BYTES);
        }
        String type = TIKA.detect(content);
        if (!ACCEPTED_TYPES.contains(type)) {
            throw new LogoTypeRejected();
        }
        int[] size = dimensions(content, type);
        if (size[0] < MIN_SIDE || size[1] < MIN_SIDE || size[0] > MAX_SIDE || size[1] > MAX_SIDE) {
            throw new LogoDimensionsRejected();
        }
        BufferedImage decoded = decode(content, type);
        BufferedImage fitted;
        try {
            fitted = fit(decoded);
        } catch (RuntimeException e) {
            // Modèle de couleur que Java décode mais ne sait pas redessiner : refus clair, jamais une 500
            throw new LogoUnreadable(e);
        }
        return writePng(fitted);
    }

    /** Largeur et hauteur lues dans l'en-tête de l'image, sans la décoder. */
    private static int[] dimensions(byte[] content, String type) {
        ImageReader reader = readerFor(type);
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            reader.setInput(in, true, true);
            return new int[] {reader.getWidth(0), reader.getHeight(0)};
        } catch (IOException | RuntimeException e) {
            throw new LogoUnreadable(e);
        } finally {
            reader.dispose();
        }
    }

    private static BufferedImage decode(byte[] content, String type) {
        ImageReader reader = readerFor(type);
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            reader.setInput(in, true, true);
            BufferedImage image = reader.read(0);
            if (image == null) {
                throw new IOException("Aucune image décodée");
            }
            int colorSpace = image.getColorModel().getColorSpace().getType();
            if (colorSpace != ColorSpace.TYPE_RGB && colorSpace != ColorSpace.TYPE_GRAY) {
                // CMYK, YCCK ou espace inconnu : les couleurs ne seraient pas fidèles, on refuse plutôt que de deviner
                throw new IOException("Espace colorimétrique non pris en charge");
            }
            return image;
        } catch (IOException | RuntimeException e) {
            // JPEG CMYK ou YCCK, PNG tronqué ou corrompu : refus clair, pas une 500
            throw new LogoUnreadable(e);
        } finally {
            reader.dispose();
        }
    }

    private static ImageReader readerFor(String mimeType) {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByMIMEType(mimeType);
        if (!readers.hasNext()) {
            throw new LogoUnreadable(new IllegalStateException("Aucun lecteur pour " + mimeType));
        }
        return readers.next();
    }

    /** L'image réduite dans le cadre de 512 x 512, proportions gardées, jamais agrandie. */
    private static BufferedImage fit(BufferedImage source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int type = source.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        if (width <= TARGET_SIDE && height <= TARGET_SIDE) {
            return source.getType() == type ? source : redraw(source, width, height, type,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        }
        double scale = (double) TARGET_SIDE / Math.max(width, height);
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));
        // Réduction par moitiés successives (moyenne bilinéaire), puis un dernier pas bicubique : bien meilleur
        // qu'un seul pas quand l'image est très grande, et sans repliement visible des fins détails.
        BufferedImage current = source;
        while (current.getWidth() / 2 >= targetWidth && current.getHeight() / 2 >= targetHeight) {
            current = redraw(current, current.getWidth() / 2, current.getHeight() / 2, type,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        }
        if (current.getWidth() != targetWidth || current.getHeight() != targetHeight || current.getType() != type) {
            current = redraw(current, targetWidth, targetHeight, type, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        }
        return current;
    }

    private static BufferedImage redraw(BufferedImage source, int width, int height, int type, Object interpolation) {
        BufferedImage target = new BufferedImage(width, height, type);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    /** PNG sans métadonnées (aucun bloc tEXt, iTXt, zTXt, eXIf...), écrit dans un flux en mémoire. */
    private static byte[] writePng(BufferedImage image) {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("png");
        if (!writers.hasNext()) {
            throw new IllegalStateException("Aucun écrivain PNG disponible");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), writer.getDefaultWriteParam());
        } catch (IOException e) {
            throw new IllegalStateException("Écriture du PNG impossible", e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
