import { CrmMessage } from '../crm-shared';
import { UploadError } from './upload-queue';

/**
 * Message traduit d'un envoi en echec : cle de traduction (et valeurs deja mises en forme), ou `detail`
 * du serveur. `formatBytes` ecrit une taille dans la langue courante (voir BytesPipe) ; aucun nom de
 * fichier n'entre dans un message.
 */
export function uploadErrorMessage(
  error: UploadError,
  formatBytes: (bytes: number) => string,
): CrmMessage {
  switch (error.kind) {
    case 'refusal': {
      const refusal = error.refusal;
      if (refusal.code === 'extension') {
        return { key: 'documents.errors.extension' };
      }
      if (refusal.code === 'tooLarge') {
        return { key: 'documents.errors.tooLarge', params: { max: formatBytes(refusal.maxBytes) } };
      }
      return {
        key: 'documents.errors.quota',
        params: { remaining: formatBytes(refusal.remainingBytes) },
      };
    }
    case 'rejected':
      return { key: `documents.reasons.${error.reason}` };
    case 'server':
      return { detail: error.detail };
    case 'network':
      return { key: 'documents.errors.network' };
    case 'generic':
      return { key: 'common.genericError' };
  }
}
