/**
 * Controles avant envoi d'un fichier : un message immediat, sans attendre le serveur (qui reste la
 * reference : il detecte le type sur le contenu, applique le quota et la taille maximale).
 */

/**
 * Types acceptes au depot : COPIE de `FileTypePolicy.ALLOWED` (backend, module files). A maintenir avec
 * lui : un type ajoute cote serveur doit l'etre ici, sinon l'ecran le refusera avant l'envoi. Le serveur
 * juge le type sur le CONTENU ; ici, seule l'extension du nom est connue.
 */
export const ACCEPTED_FILE_TYPES = [
  { mime: 'application/pdf', extensions: ['pdf'] },
  { mime: 'image/jpeg', extensions: ['jpg', 'jpeg'] },
  { mime: 'image/png', extensions: ['png'] },
  { mime: 'image/heic', extensions: ['heic', 'heif'] },
  { mime: 'image/heif', extensions: ['heif', 'heic'] },
  {
    mime: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    extensions: ['docx'],
  },
  {
    mime: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    extensions: ['xlsx'],
  },
  { mime: 'text/plain', extensions: ['txt', 'csv'] },
  { mime: 'text/csv', extensions: ['csv'] },
] as const;

/** Extensions acceptees, en minuscules, sans point. */
export const ACCEPTED_EXTENSIONS: ReadonlySet<string> = new Set(
  ACCEPTED_FILE_TYPES.flatMap((type) => type.extensions),
);

/**
 * Valeur de l'attribut `accept` du selecteur de fichiers. Types et extensions : sur un telephone, les
 * types d'image font proposer l'appareil photo et la galerie en plus des fichiers.
 */
export const FILE_INPUT_ACCEPT: string = [
  ...new Set([
    ...ACCEPTED_FILE_TYPES.map((type) => type.mime),
    ...[...ACCEPTED_EXTENSIONS].map((extension) => '.' + extension),
  ]),
].join(',');

/** Extension d'un nom, en minuscules, sans point (vide s'il n'y en a pas) : comme `FileNames.extension`. */
export function fileExtension(name: string): string {
  const dot = name.lastIndexOf('.');
  return dot < 0 || dot === name.length - 1 ? '' : name.slice(dot + 1).toLowerCase();
}

/** Limites connues de l'agence (GET /files/usage) ; nul tant qu'elles ne sont pas chargees. */
export interface UploadLimits {
  /** Taille maximale d'un fichier, en octets. */
  readonly maxFileBytes: number | null;
  /** Espace restant (quota - utilise), en octets, corbeille comprise. */
  readonly remainingBytes: number | null;
}

/** Motif de refus avant envoi : code et valeurs en octets, mis en forme par l'ecran selon la langue. */
export type UploadRefusal =
  | { readonly code: 'extension' }
  | { readonly code: 'tooLarge'; readonly maxBytes: number }
  | { readonly code: 'quota'; readonly remainingBytes: number };

/**
 * Refus d'un fichier avant envoi, ou null. Ordre : extension, taille maximale, espace restant. Un
 * controle dont la limite est inconnue est ignore (le serveur decidera).
 */
export function checkBeforeUpload(
  file: { readonly name: string; readonly size: number },
  limits: UploadLimits,
): UploadRefusal | null {
  if (!ACCEPTED_EXTENSIONS.has(fileExtension(file.name))) {
    return { code: 'extension' };
  }
  if (limits.maxFileBytes !== null && file.size > limits.maxFileBytes) {
    return { code: 'tooLarge', maxBytes: limits.maxFileBytes };
  }
  if (limits.remainingBytes !== null && file.size > limits.remainingBytes) {
    return { code: 'quota', remainingBytes: Math.max(0, limits.remainingBytes) };
  }
  return null;
}
