/** Delai avant de liberer l'URL temporaire : le navigateur a lu le blob des le clic, ceci est une marge. */
export const REVOKE_DELAY_MS = 10_000;

/**
 * Enregistre un contenu deja recu en memoire sous le nom donne : lien temporaire (`URL.createObjectURL`)
 * avec l'attribut `download`, clic, puis liberation de l'URL. Necessaire parce que le jeton d'acces est dans
 * un en-tete : un simple lien vers l'API ne pourrait pas le porter. Le nom n'est jamais mis dans l'URL.
 */
export function saveBlob(doc: Document, blob: Blob, name: string): void {
  const url = URL.createObjectURL(blob);
  const link = doc.createElement('a');
  link.href = url;
  link.download = name;
  link.rel = 'noopener';
  link.hidden = true;
  doc.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), REVOKE_DELAY_MS);
}
