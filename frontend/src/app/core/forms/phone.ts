import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';

/** Separateurs ignores : espaces, points, tirets, parentheses. */
const SEPARATORS = /[\s.\-()]/g;
/** Numero marocain : 0 puis 9 chiffres, le premier entre 5 et 8 (0661000000, 0524000000). */
const MOROCCAN_LOCAL = /^0[5-8]\d{8}$/;
/** Indicatif du Maroc : +212 ou 00212. */
const MOROCCAN_PREFIX = /^(?:\+|00)212/;
/** Marocain international : +212 ou 00212, puis 9 chiffres, le premier entre 5 et 8. */
const MOROCCAN_INTERNATIONAL = /^(?:\+|00)212[5-8]\d{8}$/;
/** Autre international : + ou 00, puis 8 a 15 chiffres. */
const INTERNATIONAL = /^(?:\+|00)\d{8,15}$/;

/**
 * Vraisemblance d'un numero de telephone saisi. Regle de plausibilite seulement : la reference
 * reste le controle du serveur (libphonenumber) ; aucune bibliotheque de telephonie dans le
 * navigateur (taille). Une valeur vide est acceptee.
 */
export function isPlausiblePhone(value: string): boolean {
  const compact = value.replace(SEPARATORS, '');
  if (compact === '') {
    return true;
  }
  if (MOROCCAN_PREFIX.test(compact)) {
    return MOROCCAN_INTERNATIONAL.test(compact);
  }
  return MOROCCAN_LOCAL.test(compact) || INTERNATIONAL.test(compact);
}

/**
 * Erreur `phone` pour un numero invraisemblable (voir isPlausiblePhone), signalee avant l'envoi.
 * La valeur envoyee reste la saisie, sans transformation.
 */
export function phoneValidator(): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null =>
    typeof control.value !== 'string' || isPlausiblePhone(control.value) ? null : { phone: true };
}
