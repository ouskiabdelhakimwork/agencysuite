import { HttpErrorResponse } from '@angular/common/http';

/** Prefixe des types RFC 9457 emis par le backend (urn:agencysuite:problem:<code>). */
export const PROBLEM_TYPE_PREFIX = 'urn:agencysuite:problem:';

interface ProblemBody {
  readonly type?: unknown;
  readonly detail?: unknown;
}

function problemBody(error: unknown): ProblemBody | null {
  if (!(error instanceof HttpErrorResponse)) {
    return null;
  }
  const body: unknown = error.error;
  return typeof body === 'object' && body !== null ? (body as ProblemBody) : null;
}

/** Code du probleme (ex. « last-manager »), ou null si la reponse n'est pas un probleme du backend. */
export function problemCode(error: unknown): string | null {
  const type = problemBody(error)?.type;
  return typeof type === 'string' && type.startsWith(PROBLEM_TYPE_PREFIX)
    ? type.slice(PROBLEM_TYPE_PREFIX.length)
    : null;
}

/**
 * Propriete supplementaire d'un probleme du backend (ex. `candidates` d'un doublon probable), ou
 * undefined si la reponse n'est pas un probleme du backend. La valeur reste a valider par l'appelant.
 */
export function problemProperty(error: unknown, name: string): unknown {
  if (problemCode(error) === null) {
    return undefined;
  }
  const body = problemBody(error) as Readonly<Record<string, unknown>>;
  return Object.hasOwn(body, name) ? body[name] : undefined;
}

/**
 * Message traduit par le serveur (champ `detail`, selon Accept-Language), seulement pour un
 * probleme du backend. Sinon null : l'appelant affiche un message generique traduit, jamais
 * un message technique brut.
 */
export function problemDetail(error: unknown): string | null {
  if (problemCode(error) === null) {
    return null;
  }
  const detail = problemBody(error)?.detail;
  return typeof detail === 'string' && detail.trim() !== '' ? detail : null;
}
