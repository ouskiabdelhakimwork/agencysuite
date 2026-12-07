import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';
import { CrmSort, STALE_VERSION } from '../core/api/crm';
import { problemCode, problemDetail } from '../core/http/problem';
import { FieldMap, applyServerErrors } from '../core/http/server-errors';
import { Notice } from '../core/ui/notice';

/** Permissions lues par les ecrans du CRM (confort d'affichage : le serveur controle chaque appel). */
export const CRM_WRITE = 'crm.write';
export const IDENTITY_READ = 'identity.read';

export type LoadState = 'loading' | 'ready' | 'error';

/**
 * Message d'un ecran : cle de traduction (et ses parametres), ou `detail` traduit par le
 * serveur ; `stale` pour un conflit de version (message traduit et bouton « Recharger »).
 */
export interface CrmMessage {
  readonly key?: string;
  readonly params?: Readonly<Record<string, unknown>>;
  readonly detail?: string;
  readonly stale?: boolean;
}

export const GENERIC_ERROR: CrmMessage = { key: 'common.genericError' };

/** Erreur d'un appel : conflit de version, `detail` d'un probleme du backend, ou message generique. */
export function crmError(error: unknown): CrmMessage {
  if (problemCode(error) === STALE_VERSION) {
    return { key: 'common.stale.message', stale: true };
  }
  const detail = problemDetail(error);
  return detail ? { detail } : GENERIC_ERROR;
}

/**
 * Erreur d'enregistrement d'un formulaire : les erreurs de champ d'un 400 validation-failed
 * s'affichent sous leurs champs (applyServerErrors) ; le bandeau `message` (par defaut celui de
 * crmError) n'est rendu que s'il reste des erreurs non rattachees ou si la reponse n'en porte pas.
 */
export function serverFormError(
  form: AbstractControl,
  error: unknown,
  fieldMap: FieldMap = {},
  message: CrmMessage = crmError(error),
): CrmMessage | null {
  const unattached = applyServerErrors(form, error, fieldMap);
  return unattached !== null && unattached.length === 0 ? null : message;
}

export function successNotice(key: string): Notice {
  return { kind: 'success', key };
}

/** Erreur d'une action hors formulaire : `detail` du serveur ou message generique. */
export function errorNotice(error: unknown): Notice {
  return messageNotice(crmError(error));
}

/** Message d'erreur deja calcule, affiche en bandeau. */
export function messageNotice({ key, params, detail }: CrmMessage): Notice {
  return { kind: 'error', key, params, detail };
}

/** Equivalent de @NotBlank : des espaces seuls sont refuses. */
export const notBlank: ValidatorFn = (control: AbstractControl): ValidationErrors | null =>
  typeof control.value === 'string' && control.value.trim() === '' && control.value !== ''
    ? { required: true }
    : null;

/** Libelle d'une valeur d'enum : cle `<prefix>.<VALEUR>` si connue, sinon un libelle neutre. */
export function enumKey(
  prefix: string,
  values: readonly string[],
  value: string | null | undefined,
): string {
  return value && values.includes(value) ? `${prefix}.${value}` : 'common.unknownValue';
}

/** Libelles des tris proposes. */
export const SORT_KEYS: Readonly<Record<CrmSort, string>> = {
  name: 'common.list.sort.name',
  '-createdAt': 'common.list.sort.newest',
  '-updatedAt': 'common.list.sort.updated',
};

/** Valeur d'une liste deroulante ou d'un champ. */
export function fieldValue(event: Event): string {
  return (event.target as HTMLInputElement | HTMLSelectElement).value;
}
