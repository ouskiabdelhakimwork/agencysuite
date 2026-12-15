/**
 * Paires texte / fond réellement utilisées par l'interface, exprimées en jetons de design
 * (styles/_tokens.scss). Données pures, sans import : le test design-tokens.spec.ts vérifie que
 * chacune atteint son seuil WCAG AA, et core/branding/brand-theme.spec.ts rejoue la même liste avec
 * les couleurs d'agences (US-108) : les jetons de marque dérivés doivent tenir les mêmes seuils.
 *
 * Ajouter ici toute nouvelle combinaison de couleurs qui porte du texte.
 */
export interface ContrastPair {
  /** Jeton de la couleur du texte, sans `--`. */
  readonly foreground: string;
  /** Jeton de la couleur du fond, sans `--`. */
  readonly background: string;
  /** Où la paire est utilisée. */
  readonly usage: string;
  /**
   * Seuil minimal : 4,5 par défaut (texte normal), 3 pour un texte large (gras de 18,66 px ou plus)
   * ou pour un composant d'interface (WCAG 1.4.11 : bordure de champ, de bouton).
   */
  readonly minimum?: number;
}

export const CONTRAST_PAIRS: readonly ContrastPair[] = [
  // Texte courant
  { foreground: 'text', background: 'surface-card', usage: 'texte et titres sur carte, en-tête' },
  { foreground: 'text', background: 'surface-page', usage: 'texte sur la zone de contenu' },
  { foreground: 'text', background: 'surface-subtle', usage: 'texte sur fond discret (colonnes)' },
  {
    foreground: 'text-muted',
    background: 'surface-card',
    usage: 'libellés, en-têtes de tableau, sous-titres, indications de champ',
  },
  {
    foreground: 'text-muted',
    background: 'surface-page',
    usage: "fil d'Ariane, onglets inactifs, textes d'aide",
  },
  {
    foreground: 'text-muted',
    background: 'surface-subtle',
    usage: 'texte discret sur fond discret (colonnes, recherche)',
  },

  // Boutons et éléments sur fond de couleur
  // Texte sur les couleurs de l'agence (US-108) : --on-primary et --on-secondary, jamais --on-color
  // (blanc fixe) ; brandTheme (core/branding) les recalcule pour chaque agence.
  {
    foreground: 'on-primary',
    background: 'brand-primary-strong',
    usage: 'bouton principal',
  },
  { foreground: 'on-color', background: 'danger', usage: 'bouton danger' },
  { foreground: 'on-color', background: 'success', usage: 'bouton de confirmation' },
  { foreground: 'on-color', background: 'accent-soft', usage: "initiales de l'avatar" },
  {
    foreground: 'on-secondary',
    background: 'brand-secondary',
    usage: "texte de l'en-tête mobile, lien d'évitement, bascule sélectionnée",
  },
  {
    foreground: 'on-primary',
    background: 'brand-primary',
    usage: 'lettres « AS » du logo (gras, 20 px : texte large ; élément de marque)',
    minimum: 3,
  },

  // Menu latéral
  { foreground: 'nav-text', background: 'brand-secondary', usage: 'texte du menu' },
  {
    foreground: 'nav-section',
    background: 'brand-secondary',
    usage: 'titres de section du menu, modules « Bientôt »',
  },
  { foreground: 'on-secondary', background: 'nav-active-bg', usage: 'élément actif du menu' },
  { foreground: 'nav-text', background: 'nav-active-bg', usage: 'pastille « Bientôt » du menu' },
  {
    foreground: 'nav-accent',
    background: 'brand-secondary',
    usage: "puce de l'élément actif du menu, sur le menu",
    minimum: 3,
  },
  {
    foreground: 'nav-accent',
    background: 'nav-active-bg',
    usage: "puce de l'élément actif du menu, sur son fond",
    minimum: 3,
  },

  // Couleurs de sens
  {
    foreground: 'success',
    background: 'success-bg',
    usage: 'pastille de succès, message de succès',
  },
  { foreground: 'success', background: 'surface-card', usage: 'texte positif sur carte' },
  { foreground: 'danger', background: 'danger-bg', usage: 'pastille du rôle, erreurs, « Échue »' },
  { foreground: 'danger', background: 'surface-card', usage: "message d'erreur sur carte" },
  { foreground: 'danger', background: 'surface-page', usage: "message d'erreur sur la page" },
  { foreground: 'warning', background: 'warning-bg', usage: 'pastille et message d’avertissement' },
  { foreground: 'warning', background: 'surface-card', usage: 'avertissement sur carte' },
  { foreground: 'neutral-text', background: 'neutral-bg', usage: 'pastilles neutres, archivé' },
  { foreground: 'info', background: 'info-bg', usage: 'statut de demande « Nouvelle »' },
  { foreground: 'violet', background: 'violet-bg', usage: 'statut de demande « Devis envoyé »' },

  // Composants d'interface (WCAG 1.4.11, non-texte : 3:1). La « couleur de texte » est ici celle de
  // la bordure : elle doit se détacher du fond de la carte et de celui de la page.
  {
    foreground: 'border-strong',
    background: 'surface-card',
    usage: 'bordure des champs et des boutons secondaires sur carte',
    minimum: 3,
  },
  {
    foreground: 'border-strong',
    background: 'surface-page',
    usage: 'bordure des champs et des boutons secondaires posés sur la page',
    minimum: 3,
  },
  {
    foreground: 'accent-soft',
    background: 'neutral-bg',
    usage: "remplissage d'une jauge ou d'une barre de progression sur sa piste",
    minimum: 3,
  },
  {
    foreground: 'danger',
    background: 'neutral-bg',
    usage: "remplissage d'alerte (espace utilisé au-delà de 90 %) sur sa piste",
    minimum: 3,
  },
];
