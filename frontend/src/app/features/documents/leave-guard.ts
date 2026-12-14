import { CanDeactivateFn } from '@angular/router';

/**
 * Un ecran qui peut avoir des envois de fichiers en cours (l'espace de documents, ou la fiche qui l'affiche
 * dans un onglet). `confirmLeave` rend vrai tout de suite quand rien n'est en cours ; sinon l'ecran demande
 * confirmation par la boite de dialogue de l'application et rend la reponse. Si l'utilisateur confirme, les
 * envois en cours sont deja annules (requetes interrompues) quand la promesse se resout a vrai.
 */
export interface LeavesWithUploads {
  confirmLeave(): boolean | Promise<boolean>;
}

/**
 * Quitte l'onglet Documents d'une fiche (changement d'onglet, qui n'est pas une navigation du routeur) : `proceed`
 * s'execute tout de suite si rien n'est en cours, sinon seulement apres la confirmation de l'utilisateur.
 */
export function proceedIfMayLeave(
  screen: LeavesWithUploads | undefined,
  proceed: () => void,
): void {
  const answer = screen?.confirmLeave() ?? true;
  if (answer === true) {
    proceed();
  } else if (answer !== false) {
    void answer.then((leave) => {
      if (leave) {
        proceed();
      }
    });
  }
}

/**
 * Garde de sortie des ecrans Documents (`/documents`, fiche client, fiche voyageur) : on ne quitte pas un envoi
 * en cours sans l'avoir confirme. Aucune question quand il n'y a pas d'envoi, ni quand seule l'analyse
 * antivirus est en attente (le serveur continue sans le navigateur). La fermeture ou le rechargement de
 * l'onglet est couvert a part, par l'ecouteur `beforeunload` de l'espace de documents.
 *
 * Le routeur donne `null` quand la route n'a pas d'ecran actif (pas de sortie de routeur, ecran pas encore
 * charge) : il n'y a alors rien a perdre.
 */
export const leaveWithUploads: CanDeactivateFn<LeavesWithUploads> = (component) =>
  (component as LeavesWithUploads | null)?.confirmLeave() ?? true;
