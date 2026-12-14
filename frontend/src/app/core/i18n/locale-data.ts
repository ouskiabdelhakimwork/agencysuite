import { registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';

/**
 * Donnees de langue pour `formatDate` d'Angular (voir `date-time.ts`, seul appelant) : l'anglais (en-US)
 * est inclus par defaut ; le francais doit etre enregistre (mois en lettres de la date seule), sinon
 * `formatDate(..., 'fr')` leve une erreur. Pas de donnees `ar` : les dates arabes sont ecrites avec le
 * motif numerique et la locale en-US (la locale `ar` d'Angular separait la date par des marques de
 * direction), et une date formatee en `ar` par erreur leve une erreur au lieu d'etre mal affichee.
 * Idempotent.
 */
export function registerAppLocales(): void {
  registerLocaleData(localeFr, 'fr');
}
