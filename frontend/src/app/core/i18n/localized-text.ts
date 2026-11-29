/**
 * Texte saisi par l'agence dans plusieurs langues (LocalizedText du backend) :
 * `{"fr": "...", "ar": "...", "en": "..."}`, une langue vide etant absente. Le choix de la langue
 * affichee, et le repli, se font ici, jamais cote serveur.
 */
export const TEXT_LANGUAGES = ['fr', 'ar', 'en'] as const;
export type TextLanguage = (typeof TEXT_LANGUAGES)[number];

export type LocalizedText = Readonly<Partial<Record<string, string>>>;

/** Ordre de repli apres la langue de l'interface. */
const FALLBACK: readonly TextLanguage[] = ['fr', 'en', 'ar'];

export interface LocalizedValue {
  /** Langue du texte retenu : a poser en `lang` (et `dir="rtl"` pour l'arabe). */
  readonly lang: TextLanguage;
  readonly value: string;
}

/**
 * Texte dans la langue de l'interface, sinon dans la premiere langue disponible parmi fr, en,
 * ar ; null si aucune langue n'est renseignee.
 */
export function pickLocalized(
  text: LocalizedText | null | undefined,
  lang: string,
): LocalizedValue | null {
  if (!text) {
    return null;
  }
  const order = [lang, ...FALLBACK.filter((l) => l !== lang)];
  for (const candidate of order) {
    const value = text[candidate]?.trim();
    if (value && isTextLanguage(candidate)) {
      return { lang: candidate, value };
    }
  }
  return null;
}

/** Valeur seule de {@link pickLocalized}. */
export function localizedText(text: LocalizedText | null | undefined, lang: string): string | null {
  return pickLocalized(text, lang)?.value ?? null;
}

/** Sens d'ecriture d'une langue de texte. */
export function textDir(lang: string): 'rtl' | 'ltr' {
  return lang === 'ar' ? 'rtl' : 'ltr';
}

function isTextLanguage(value: string): value is TextLanguage {
  return (TEXT_LANGUAGES as readonly string[]).includes(value);
}
