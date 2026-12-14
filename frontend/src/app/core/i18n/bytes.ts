import { Pipe, PipeTransform, inject } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { LanguageService } from './language.service';

/** Unites de taille, par puissances de 1024 (la limite d'un fichier est de 25 x 1024 x 1024 octets). */
export const BYTE_UNITS = ['B', 'KB', 'MB', 'GB', 'TB'] as const;
export type ByteUnit = (typeof BYTE_UNITS)[number];

/**
 * Chiffres latins dans toutes les langues, arabe compris (comme les dates et les montants) ; seule la
 * virgule decimale et le groupement suivent le francais.
 */
function numberFormat(lang: string, fractionDigits: number): Intl.NumberFormat {
  return new Intl.NumberFormat(lang === 'fr' ? 'fr-FR' : 'en-US', {
    maximumFractionDigits: fractionDigits,
  });
}

/**
 * Taille lisible : valeur arrondie (une decimale sous 10, aucune au-dela) et unite. Une valeur qui
 * arrondit a 1024 passe a l'unite suivante (1 023,96 Ko s'ecrit « 1 Mo »).
 */
export function splitBytes(bytes: number, lang: string): { value: string; unit: ByteUnit } {
  let amount = Math.max(0, bytes);
  let index = 0;
  while (amount >= 1024 && index < BYTE_UNITS.length - 1) {
    amount /= 1024;
    index++;
  }
  const digits = index === 0 ? 0 : amount < 10 ? 1 : 0;
  const rounded = Number(amount.toFixed(digits));
  if (rounded >= 1024 && index < BYTE_UNITS.length - 1) {
    return { value: numberFormat(lang, 0).format(1), unit: BYTE_UNITS[index + 1] };
  }
  return { value: numberFormat(lang, digits).format(rounded), unit: BYTE_UNITS[index] };
}

/**
 * Taille d'un fichier ou d'un espace : « 1,5 Mo » (FR), « 1.5 MB » (EN), « 1.5 ميغابايت » (AR, chiffres
 * latins). A afficher dans un <bdi>. Impur : suit la langue courante et l'arrivee des traductions.
 */
@Pipe({ name: 'bytes', pure: false })
export class BytesPipe implements PipeTransform {
  private readonly translate = inject(TranslateService);
  private readonly language = inject(LanguageService);

  transform(bytes: number | null | undefined): string {
    if (bytes === null || bytes === undefined || !Number.isFinite(bytes)) {
      return '—';
    }
    const { value, unit } = splitBytes(bytes, this.language.current().code);
    return `${value} ${this.translate.instant('common.units.' + unit)}`;
  }
}
