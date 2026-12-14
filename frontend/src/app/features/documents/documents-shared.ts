import { HttpErrorResponse } from '@angular/common/http';

/** Autorisation de gestion des fichiers des autres (gerant) : confort d'affichage, le serveur decide. */
export const FILES_MANAGE = 'files.manage';

/** Isole une valeur du sens de lecture environnant (U+2068 ... U+2069) : « 25 Mo » dans une phrase arabe. */
export function isolate(text: string): string {
  return `⁨${text}⁩`;
}

export function isNotFound(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 404;
}
