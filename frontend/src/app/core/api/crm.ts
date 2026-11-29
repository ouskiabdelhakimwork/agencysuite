import { ParamMap } from '@angular/router';
import { problemCode, problemProperty } from '../http/problem';

/**
 * Elements communs aux API du CRM (clients et voyageurs) : tri, page, doublon probable, et
 * lecture de l'etat d'une liste depuis l'URL. Types ecrits a la main d'apres les DTO Java
 * (dette notee : les generer depuis l'OpenAPI).
 */

/** Tris des listes, alignes sur le parametre `sort` des controleurs (name par defaut). */
export const CRM_SORTS = ['name', '-createdAt', '-updatedAt'] as const;
export type CrmSort = (typeof CRM_SORTS)[number];
export const DEFAULT_SORT: CrmSort = 'name';

export function isCrmSort(value: unknown): value is CrmSort {
  return typeof value === 'string' && (CRM_SORTS as readonly string[]).includes(value);
}

/** Taille de page des listes du CRM (defaut du serveur). */
export const CRM_PAGE_SIZE = 25;

/** Page de resultats (records CustomerPage et TravelerPage). */
export interface PageResponse<T> {
  readonly items: readonly T[];
  readonly page: number;
  readonly size: number;
  readonly totalElements: number;
  readonly totalPages: number;
}

/** Codes RFC 9457 traites par les ecrans du CRM. */
export const POSSIBLE_DUPLICATE = 'possible-duplicate';
export const STALE_VERSION = 'stale-version';

/** Criteres communs d'un doublon probable (enum PossibleDuplicateException.Criterion). */
export const DUPLICATE_CRITERIA = ['EMAIL', 'PHONE', 'ICE', 'NAME_AND_BIRTH_DATE'] as const;
export type DuplicateCriterion = (typeof DUPLICATE_CRITERIA)[number];

export function isDuplicateCriterion(value: unknown): value is DuplicateCriterion {
  return typeof value === 'string' && (DUPLICATE_CRITERIA as readonly string[]).includes(value);
}

/**
 * Fiche existante semblable (records Candidate et TravelerCandidate), ramenee a une forme
 * commune : nom affiche et criteres communs. Jamais de date de naissance (le serveur ne la
 * renvoie pas).
 */
export interface DuplicateCandidate {
  readonly id: string;
  readonly name: string;
  readonly criteria: readonly string[];
}

/**
 * Candidats d'un 409 possible-duplicate, ou null pour toute autre erreur. Clients : `name` ;
 * voyageurs : `lastName` et `firstName`. Une entree mal formee est ignoree.
 */
export function duplicateCandidates(error: unknown): DuplicateCandidate[] | null {
  if (problemCode(error) !== POSSIBLE_DUPLICATE) {
    return null;
  }
  const raw = problemProperty(error, 'candidates');
  return Array.isArray(raw) ? raw.flatMap(toCandidate) : [];
}

function toCandidate(value: unknown): DuplicateCandidate[] {
  if (typeof value !== 'object' || value === null) {
    return [];
  }
  const c = value as Readonly<Record<string, unknown>>;
  if (typeof c['id'] !== 'string') {
    return [];
  }
  const name =
    typeof c['name'] === 'string'
      ? c['name']
      : [c['lastName'], c['firstName']].filter((part) => typeof part === 'string').join(' ');
  const criteria = Array.isArray(c['criteria'])
    ? c['criteria'].filter((x): x is string => typeof x === 'string')
    : [];
  return [{ id: c['id'], name, criteria }];
}

/** Identifiant UUID (les controleurs refusent tout autre format par un 400). */
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isUuid(value: unknown): value is string {
  return typeof value === 'string' && UUID_PATTERN.test(value);
}

/**
 * Etat commun d'une liste, lu dans l'URL (`?q=&archived=&page=&sort=`). `page` part de 0 ; dans
 * l'URL, elle part de 1 (numero affiche). Une valeur inattendue retombe sur le defaut : un lien
 * modifie a la main ne provoque jamais d'appel invalide.
 */
export interface ListState {
  readonly q: string;
  readonly archived: boolean;
  readonly page: number;
  readonly sort: CrmSort;
}

export function readListState(params: ParamMap): ListState {
  const page = Number(params.get('page'));
  const sort = params.get('sort');
  return {
    q: params.get('q') ?? '',
    archived: params.get('archived') === 'true',
    page: Number.isInteger(page) && page > 1 ? page - 1 : 0,
    sort: isCrmSort(sort) ? sort : DEFAULT_SORT,
  };
}

/** Parametres d'URL d'une liste ; les valeurs par defaut sont omises (null : retire de l'URL). */
export function listStateParams(state: ListState): Record<string, string | null> {
  return {
    q: state.q === '' ? null : state.q,
    archived: state.archived ? 'true' : null,
    page: state.page > 0 ? String(state.page + 1) : null,
    sort: state.sort === DEFAULT_SORT ? null : state.sort,
  };
}

/** Champ facultatif : chaine vide ou espaces seuls -> null, sinon sans espaces autour. */
export function blankToNull(value: string | null | undefined): string | null {
  const trimmed = (value ?? '').trim();
  return trimmed === '' ? null : trimmed;
}
