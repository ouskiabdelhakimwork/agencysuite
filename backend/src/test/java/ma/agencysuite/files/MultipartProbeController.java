package ma.agencysuite.files;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Point d'acces de TEST seulement : accepte un envoi {@code multipart}, que Spring et Tomcat ecrivent <b>en clair dans
 * un dossier temporaire</b> (seuil de 0 octet par defaut). Sert de temoin a {@code FilesOverHttpTest} : si ce
 * point d'acces laisse voir un fichier temporaire au surveillant, alors l'absence de fichier temporaire pendant un depot
 * normal est une vraie mesure et non un angle mort de l'instrument. Garde le fichier le temps de l'observer.
 */
@RestController
@RequestMapping("/api/v1/test-probe")
class MultipartProbeController {

    @PostMapping("/multipart")
    String receive(@RequestParam("file") MultipartFile file) throws InterruptedException {
        Thread.sleep(1500);
        return "recu " + file.getSize();
    }
}
