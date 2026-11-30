import { AbstractControl } from '@angular/forms';
import { problemProperty } from './problem';

/**
 * Codes d'erreur de champ du backend (`errors[].code` d'un 400 validation-failed), alignes sur
 * l'enum `ValidationErrorCode` ; chacun a sa cle `common.validation.<CODE>`.
 */
export const VALIDATION_CODES = [
  'REQUIRED',
  'TOO_LONG',
  'TOO_SHORT',
  'INVALID_FORMAT',
  'INVALID_EMAIL',
  'INVALID_PHONE',
  'INVALID_COUNTRY',
  'INVALID_CURRENCY',
  'INVALID_LOCALIZED_TEXT',
  'OUT_OF_RANGE',
  'INVALID_DATE',
  'INVALID',
] as const;

/** Nom de l'erreur posee sur un controle par applyServerErrors ; sa valeur est le code. */
export const SERVER_ERROR = 'server';

/** Erreur de champ renvoyee par le serveur : chemin JSON (null : l'objet entier) et code. */
export interface ServerFieldError {
  readonly field: string | null;
  readonly code: string;
}

/** Chemin JSON du serveur -> chemin du controle dans le formulaire, quand ils different. */
export type FieldMap = Readonly<Record<string, string>>;

/** Cle de traduction d'un code ; un code inconnu prend le message generique INVALID. */
export function validationKey(code: unknown): string {
  return `common.validation.${VALIDATION_CODES.find((known) => known === code) ?? 'INVALID'}`;
}

/**
 * Liste `errors` d'un probleme du backend, ou null si la reponse n'en porte pas (autre erreur,
 * propriete absente ou vide). Une entree mal formee reste comptee, sans champ, pour ne jamais
 * masquer le bandeau a tort.
 */
export function serverFieldErrors(problem: unknown): readonly ServerFieldError[] | null {
  const errors = problemProperty(problem, 'errors');
  if (!Array.isArray(errors) || errors.length === 0) {
    return null;
  }
  return errors.map((entry: unknown) => {
    const { field, code } = (typeof entry === 'object' && entry !== null ? entry : {}) as {
      field?: unknown;
      code?: unknown;
    };
    return {
      field: typeof field === 'string' && field !== '' ? field : null,
      code: typeof code === 'string' ? code : 'INVALID',
    };
  });
}

/**
 * Rattache les erreurs de champ d'un 400 validation-failed aux controles du formulaire : le
 * controle trouve par son chemin (`phone`, `name.fr`, `contacts[0].email` -> `contacts.0.email`,
 * ou celui de `fieldMap`) recoit l'erreur `server` (son code) et est marque touche. Elle disparait
 * des que l'utilisateur modifie ce champ (les validateurs du controle sont alors refaits).
 *
 * Retourne les erreurs non rattachees (champ null, inconnu ou desactive), ou null si la reponse
 * ne porte pas de liste `errors` : dans ces deux cas l'appelant garde le bandeau general.
 */
export function applyServerErrors(
  form: AbstractControl,
  problem: unknown,
  fieldMap: FieldMap = {},
): readonly ServerFieldError[] | null {
  const errors = serverFieldErrors(problem);
  if (errors === null) {
    return null;
  }
  const unattached: ServerFieldError[] = [];
  for (const error of errors) {
    const control =
      error.field === null ? null : controlAt(form, fieldMap[error.field] ?? error.field);
    if (control === null || control.disabled) {
      unattached.push(error);
      continue;
    }
    control.setErrors({ ...control.errors, [SERVER_ERROR]: error.code });
    control.markAsTouched();
  }
  return unattached;
}

function controlAt(form: AbstractControl, path: string): AbstractControl | null {
  return form.get(path.replace(/\[(\d+)\]/g, '.$1'));
}
