import { MAX_LOGO_BYTES } from '../../core/api/branding-api';
import { fileExtension } from '../documents/upload-rules';

/**
 * Contrôles d'un logo avant envoi : un message immédiat, sans attendre le serveur, qui reste la
 * référence (il reconnaît le type sur le CONTENU, lit les dimensions avant de décoder et réduit
 * l'image). Ici, seuls le nom, le type annoncé par le navigateur et la taille sont connus.
 */

/** Valeur de l'attribut `accept` du sélecteur de fichier : PNG ou JPEG seulement. */
export const LOGO_INPUT_ACCEPT = 'image/png,image/jpeg,.png,.jpg,.jpeg';

const EXTENSIONS: ReadonlySet<string> = new Set(['png', 'jpg', 'jpeg']);
const MEDIA_TYPES: ReadonlySet<string> = new Set(['image/png', 'image/jpeg']);

/** Motif de refus avant envoi. */
export type LogoRefusal = 'type' | 'empty' | 'tooLarge';

/**
 * Refus d'un fichier avant envoi, ou `null`. Ordre : type (extension PNG/JPEG, et type annoncé s'il
 * existe), fichier vide, taille maximale (1 Mio, comme le serveur).
 */
export function checkLogoFile(file: {
  readonly name: string;
  readonly size: number;
  readonly type: string;
}): LogoRefusal | null {
  if (
    !EXTENSIONS.has(fileExtension(file.name)) ||
    (file.type !== '' && !MEDIA_TYPES.has(file.type))
  ) {
    return 'type';
  }
  if (file.size === 0) {
    return 'empty';
  }
  return file.size > MAX_LOGO_BYTES ? 'tooLarge' : null;
}
