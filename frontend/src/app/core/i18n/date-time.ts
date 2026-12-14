import { formatDate } from '@angular/common';
import { Component, computed, inject, input } from '@angular/core';
import { LangCode, LanguageService } from './language.service';

/** `dateTime` : date et heure (un instant) ; `date` : la date seule (jour du calendrier ou instant). */
export type DateMode = 'dateTime' | 'date';

/** Ce qu'on ecrit a la place d'une date absente ou illisible (comme les autres champs vides). */
export const NO_DATE = '—';

/**
 * Date et heure en francais et en arabe : jour/mois/annee, chiffres latins, 24 heures, sans « ص / م »
 * (decision du 14/12/2026). C'est le format `short` d'Angular en francais ; en arabe, la locale `ar`
 * donnait « 4:14 .2026/12/14 م » (chiffres et ponctuation separes par des marques de direction). Le
 * motif est donc applique avec la locale `en-US`, qui n'ajoute aucune marque de direction.
 */
const NUMERIC_DATE_TIME = 'dd/MM/yyyy HH:mm';
const NUMERIC_DATE = 'dd/MM/yyyy';

/** Un jour du calendrier (« 2027-07-10 »), sans heure ni fuseau : date d'un voyage, de naissance... */
const CALENDAR_DAY = /^(\d{4})-(\d{2})-(\d{2})$/;
/** Un instant ISO 8601 (« 2026-12-14T16:14:00Z », avec ou sans secondes, fractions et decalage). */
const INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2})?$/;

/** Une date lue : l'instant a afficher et sa forme ISO 8601 (attribut `datetime` de `<time>`). */
export interface ParsedDate {
  readonly date: Date;
  readonly iso: string;
}

/**
 * Lit une date de l'API : un jour du calendrier (`2027-07-10`, lu a minuit local, jamais decale par
 * le fuseau) ou un instant ISO 8601. Tout le reste (vide, texte, mois 13, 30 fevrier) donne `null`.
 */
export function parseDateValue(value: string | null | undefined): ParsedDate | null {
  if (!value) {
    return null;
  }
  const day = CALENDAR_DAY.exec(value);
  if (day) {
    const [year, month, dayOfMonth] = [Number(day[1]), Number(day[2]), Number(day[3])];
    const date = new Date(2000, 0, 1);
    date.setFullYear(year, month - 1, dayOfMonth);
    // Un jour qui deborde (30 fevrier) passerait au mois suivant : illisible, pas corrige.
    const valid = date.getMonth() === month - 1 && date.getDate() === dayOfMonth;
    return valid ? { date, iso: value } : null;
  }
  if (!INSTANT.test(value)) {
    return null;
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? null : { date, iso: date.toISOString() };
}

/**
 * Point central du formatage des dates, quelle que soit la langue de l'interface (ADR-16) :
 *
 * | langue   | `dateTime`          | `date`                                   |
 * |----------|---------------------|------------------------------------------|
 * | francais | `14/12/2026 16:14`  | `10 juil. 2027` (`mediumDate`)           |
 * | arabe    | `14/12/2026 16:14`  | `10/07/2027` (chiffres latins, sans mois) |
 * | anglais  | `12/14/26, 4:14 PM` | `Jul 10, 2027` (`mediumDate`)            |
 *
 * Aucun caractere de controle bidirectionnel dans le texte produit : c'est l'affichage (`<time dir="ltr">`)
 * qui isole la date. Fuseau du navigateur. Une valeur absente ou illisible s'ecrit « — ».
 *
 * A n'appeler directement que pour une chaine (infobulle, message traduit avec parametre, texte compose) ;
 * partout ailleurs, `<app-date-time>`.
 */
export function formatDateValue(
  value: string | null | undefined,
  lang: LangCode,
  mode: DateMode,
): string {
  const parsed = parseDateValue(value);
  return parsed ? formatDateOf(parsed.date, lang, mode) : NO_DATE;
}

function formatDateOf(date: Date, lang: LangCode, mode: DateMode): string {
  const dateTime = mode === 'dateTime';
  switch (lang) {
    case 'ar':
      return formatDate(date, dateTime ? NUMERIC_DATE_TIME : NUMERIC_DATE, 'en-US');
    case 'fr':
      return dateTime
        ? formatDate(date, NUMERIC_DATE_TIME, 'en-US')
        : formatDate(date, 'mediumDate', 'fr');
    case 'en':
      return formatDate(date, dateTime ? 'short' : 'mediumDate', 'en-US');
  }
}

// TODO(etape-5): afficher les dates dans le fuseau de l'agence (parametrage) ; pour l'instant on
// utilise le fuseau du navigateur.

/**
 * Une date a l'ecran : `<time datetime="…" dir="ltr">`, isole du texte autour (dans une page arabe elle
 * reste « 14/12/2026 16:14 », a sa place dans la ligne). Suit la langue courante sans rechargement
 * (comme `BytesPipe`). Une valeur absente ou illisible donne « — », sans `<time>`. Toujours du texte.
 */
@Component({
  selector: 'app-date-time',
  template: `
    @if (view(); as v) {
      <time dir="ltr" [attr.datetime]="v.iso">{{ v.text }}</time>
    } @else {
      {{ empty }}
    }
  `,
  styles: `
    time {
      unicode-bidi: isolate;
    }
  `,
})
export class DateTime {
  /** Jour du calendrier (`2027-07-10`) ou instant ISO 8601 (`2026-12-14T16:14:00Z`), tels que l'API les renvoie. */
  readonly value = input<string | null | undefined>();
  readonly mode = input<DateMode>('dateTime');

  protected readonly empty = NO_DATE;
  private readonly language = inject(LanguageService);

  protected readonly view = computed(() => {
    const parsed = parseDateValue(this.value());
    return parsed
      ? {
          iso: parsed.iso,
          text: formatDateOf(parsed.date, this.language.current().code, this.mode()),
        }
      : null;
  });
}
