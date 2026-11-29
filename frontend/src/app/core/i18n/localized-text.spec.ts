import { localizedText, pickLocalized, textDir } from './localized-text';

describe('localized-text', () => {
  const NAME = { fr: 'Chambre double', ar: 'غرفة مزدوجة', en: 'Double room' };

  it('picks the interface language first', () => {
    expect(pickLocalized(NAME, 'ar')).toEqual({ lang: 'ar', value: 'غرفة مزدوجة' });
    expect(localizedText(NAME, 'en')).toBe('Double room');
    expect(localizedText(NAME, 'fr')).toBe('Chambre double');
  });

  it('falls back to French, then English, then Arabic', () => {
    expect(pickLocalized({ ar: 'غرفة', en: 'Room' }, 'fr')).toEqual({ lang: 'en', value: 'Room' });
    expect(pickLocalized({ fr: 'Chambre', ar: 'غرفة' }, 'en')).toEqual({
      lang: 'fr',
      value: 'Chambre',
    });
    expect(pickLocalized({ ar: 'غرفة' }, 'en')).toEqual({ lang: 'ar', value: 'غرفة' });
    expect(pickLocalized({ en: 'Room' }, 'ar')).toEqual({ lang: 'en', value: 'Room' });
    // Langue d'interface sans texte saisi possible : repli habituel.
    expect(localizedText(NAME, 'es')).toBe('Chambre double');
  });

  it('skips blank values and trims the chosen one', () => {
    expect(pickLocalized({ fr: '   ', en: ' Room ' }, 'fr')).toEqual({ lang: 'en', value: 'Room' });
  });

  it('returns null without any text', () => {
    expect(pickLocalized(null, 'fr')).toBeNull();
    expect(pickLocalized(undefined, 'fr')).toBeNull();
    expect(localizedText({}, 'fr')).toBeNull();
    expect(localizedText({ fr: '' }, 'fr')).toBeNull();
    // Langue inconnue du produit : jamais affichee.
    expect(localizedText({ es: 'Habitación' }, 'es')).toBeNull();
  });

  it('gives the writing direction of a text language', () => {
    expect(textDir('ar')).toBe('rtl');
    expect(textDir('fr')).toBe('ltr');
    expect(textDir('en')).toBe('ltr');
  });
});
