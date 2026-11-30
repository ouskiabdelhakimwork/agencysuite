import { REQUEST_STATUSES, RequestStatus, isRequestStatus } from './requests-api';

/**
 * Transitions autorisees d'une demande : copie exacte de RequestStatus.canMoveTo (backend).
 * Seul endroit du frontend ou vit cette regle ; elle ne sert qu'a l'affichage (colonnes mises en
 * evidence, menus, boutons) : le serveur reste la reference et refuse le reste (409
 * invalid-status-transition).
 *
 * <pre>
 * NEW        -> QUOTING, LOST
 * QUOTING    -> QUOTE_SENT, LOST
 * QUOTE_SENT -> QUOTING (autre proposition demandee), WON, LOST
 * LOST       -> NEW (reouverture)
 * WON        -> aucune (etat final)
 * </pre>
 */
const TRANSITIONS: Readonly<Record<RequestStatus, readonly RequestStatus[]>> = {
  NEW: ['QUOTING', 'LOST'],
  QUOTING: ['QUOTE_SENT', 'LOST'],
  QUOTE_SENT: ['QUOTING', 'WON', 'LOST'],
  LOST: ['NEW'],
  WON: [],
};

/** Vrai si une demande peut passer de `from` a `to` (jamais vrai pour le meme statut). */
export function canMoveTo(from: string, to: string): boolean {
  return isRequestStatus(from) && isRequestStatus(to) && TRANSITIONS[from].includes(to);
}

/** Statuts atteignables depuis `from`, dans l'ordre des colonnes ; aucun pour un statut inconnu. */
export function allowedTargets(from: string): RequestStatus[] {
  return REQUEST_STATUSES.filter((to) => canMoveTo(from, to));
}
