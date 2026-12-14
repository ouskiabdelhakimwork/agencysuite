import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import { DateMode, DateTime, NO_DATE, formatDateValue, parseDateValue } from './date-time';
import { LangCode, LanguageService } from './language.service';
import { registerAppLocales } from './locale-data';

/** Marques et isolats de direction (LRM, RLM, ALM, LRE..RLO, LRI..PDI) : jamais dans le texte produit. */
const BIDI_CONTROLS = /[‎‏؜‪-‮⁦-⁩]/;

/** Espace fine insecable que l'anglais d'Angular 22 met avant « AM / PM » (affichage anglais inchange). */
const NNBSP = ' ';

const LANGUAGES: readonly LangCode[] = ['fr', 'ar', 'en'];
const MODES: readonly DateMode[] = ['dateTime', 'date'];

// Instants sans decalage : lus a l'heure locale, donc le meme texte quel que soit le fuseau de la machine.
const AFTERNOON = '2026-12-14T16:14:00';

beforeAll(() => registerAppLocales());

describe('formatDateValue', () => {
  it.each([
    ['fr', '14/12/2026 16:14'],
    ['ar', '14/12/2026 16:14'],
    ['en', `12/14/26, 4:14${NNBSP}PM`],
  ] as const)('writes date and time in %s', (lang, expected) => {
    expect(formatDateValue(AFTERNOON, lang, 'dateTime')).toBe(expected);
  });

  it.each([
    ['fr', '10 juil. 2027'],
    ['ar', '10/07/2027'],
    ['en', 'Jul 10, 2027'],
  ] as const)(
    'writes a calendar day in %s (French and English keep the month name)',
    (lang, expected) => {
      expect(formatDateValue('2027-07-10', lang, 'date')).toBe(expected);
    },
  );

  it.each([
    ['midnight', '2026-12-14T00:00:00', '00:00', '12:00', 'AM'],
    ['noon', '2026-12-14T12:00:00', '12:00', '12:00', 'PM'],
    ['23:59', '2026-12-14T23:59:00', '23:59', '11:59', 'PM'],
  ])('writes %s on 24 hours in French and Arabic', (_name, value, time, englishTime, meridiem) => {
    expect(formatDateValue(value, 'fr', 'dateTime')).toBe(`14/12/2026 ${time}`);
    expect(formatDateValue(value, 'ar', 'dateTime')).toBe(`14/12/2026 ${time}`);
    expect(formatDateValue(value, 'en', 'dateTime')).toBe(
      `12/14/26, ${englishTime}${NNBSP}${meridiem}`,
    );
  });

  it('pads single-digit days, months, hours and minutes in French and Arabic', () => {
    expect(formatDateValue('2026-03-05T09:07:00', 'fr', 'dateTime')).toBe('05/03/2026 09:07');
    expect(formatDateValue('2026-03-05T09:07:00', 'ar', 'dateTime')).toBe('05/03/2026 09:07');
    expect(formatDateValue('2026-03-05', 'ar', 'date')).toBe('05/03/2026');
  });

  it('writes only the date of an instant in date mode', () => {
    expect(formatDateValue('2026-12-14T23:59:00', 'ar', 'date')).toBe('14/12/2026');
    expect(formatDateValue('2026-12-14T23:59:00', 'fr', 'date')).toBe('14 déc. 2026');
    expect(formatDateValue('2026-12-14T23:59:00', 'en', 'date')).toBe('Dec 14, 2026');
  });

  it('never shifts a calendar day with the time zone', () => {
    // 2027-07-10 lu comme un instant UTC deviendrait le 9 dans un fuseau a l'ouest de Greenwich.
    expect(formatDateValue('2027-07-10', 'ar', 'date')).toBe('10/07/2027');
    expect(formatDateValue('2027-01-01', 'ar', 'date')).toBe('01/01/2027');
    expect(formatDateValue('2027-12-31', 'ar', 'date')).toBe('31/12/2027');
  });

  it('accepts an instant with seconds, fractions and an offset', () => {
    expect(formatDateValue('2026-12-14T16:14', 'ar', 'dateTime')).toBe('14/12/2026 16:14');
    expect(formatDateValue('2026-12-14T16:14:59.123456789', 'ar', 'dateTime')).toBe(
      '14/12/2026 16:14',
    );
    expect(formatDateValue('2026-12-14T16:14:00Z', 'ar', 'dateTime')).toMatch(
      /^\d{2}\/\d{2}\/\d{4} \d{2}:\d{2}$/,
    );
    expect(formatDateValue('2026-12-14T16:14:00+01:00', 'fr', 'dateTime')).toMatch(
      /^\d{2}\/\d{2}\/\d{4} \d{2}:\d{2}$/,
    );
  });

  it.each([
    null,
    undefined,
    '',
    ' ',
    'abc',
    '14/12/2026',
    '2026-13-01',
    '2026-02-30',
    '2026-12-14T25:00:00',
  ])('writes a dash for %j in every language and mode', (value) => {
    for (const lang of LANGUAGES) {
      for (const mode of MODES) {
        expect(formatDateValue(value, lang, mode)).toBe(NO_DATE);
      }
    }
  });

  it('writes Latin digits only in Arabic', () => {
    expect(formatDateValue(AFTERNOON, 'ar', 'dateTime')).toMatch(/^[0-9/: ]+$/);
    expect(formatDateValue('2027-07-10', 'ar', 'date')).toMatch(/^[0-9/]+$/);
  });

  it('contains no bidirectional control character, whatever the language, mode or value', () => {
    const values = [
      AFTERNOON,
      '2026-12-14T00:00:00',
      '2026-12-14T12:00:00',
      '2026-12-14T23:59:00',
      '2026-03-05T09:07:00',
      '2027-07-10',
      '1990-04-12',
    ];
    for (const lang of LANGUAGES) {
      for (const mode of MODES) {
        for (const value of values) {
          expect(formatDateValue(value, lang, mode)).not.toMatch(BIDI_CONTROLS);
        }
      }
    }
  });
});

describe('parseDateValue', () => {
  it('keeps a calendar day as written', () => {
    expect(parseDateValue('2027-07-10')?.iso).toBe('2027-07-10');
  });

  it('normalises an instant to ISO 8601 in UTC', () => {
    expect(parseDateValue('2026-12-14T16:14:00Z')?.iso).toBe('2026-12-14T16:14:00.000Z');
    expect(parseDateValue('2026-12-14T17:14:00+01:00')?.iso).toBe('2026-12-14T16:14:00.000Z');
    expect(parseDateValue('2026-12-14T16:14:00.123456Z')?.iso).toBe('2026-12-14T16:14:00.123Z');
  });

  it('refuses what is not a date', () => {
    expect(parseDateValue('')).toBeNull();
    expect(parseDateValue('hier')).toBeNull();
    expect(parseDateValue('2026-02-30')).toBeNull();
  });
});

@Component({
  imports: [DateTime],
  template: `<p>avant <app-date-time [value]="value()" [mode]="mode()" /> apres</p>`,
})
class Host {
  readonly value = signal<string | null | undefined>(AFTERNOON);
  readonly mode = signal<DateMode>('dateTime');
}

describe('DateTime', () => {
  let language: LanguageService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideTranslateService({ fallbackLang: 'fr' })],
    });
    const translate = TestBed.inject(TranslateService);
    for (const code of LANGUAGES) {
      translate.setTranslation(code, {});
    }
    language = TestBed.inject(LanguageService);
    language.use('fr');
  });

  afterEach(() => {
    language.use('fr');
  });

  function render(value: string | null | undefined, mode: DateMode = 'dateTime') {
    const fixture = TestBed.createComponent(Host);
    fixture.componentInstance.value.set(value);
    fixture.componentInstance.mode.set(mode);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    return { fixture, el, time: () => el.querySelector('time') };
  }

  it('renders a <time> with an ISO 8601 datetime, isolated left to right', () => {
    const { time } = render('2026-12-14T16:14:00Z');

    expect(time()?.getAttribute('datetime')).toBe('2026-12-14T16:14:00.000Z');
    expect(time()?.getAttribute('dir')).toBe('ltr');
    expect(time()?.textContent).toBe(formatDateValue('2026-12-14T16:14:00Z', 'fr', 'dateTime'));
  });

  it('gives a calendar day as the datetime attribute, as written', () => {
    const { time } = render('2027-07-10', 'date');

    expect(time()?.getAttribute('datetime')).toBe('2027-07-10');
    expect(time()?.textContent).toBe('10 juil. 2027');
  });

  it('writes the date and time in Arabic, the same as in French', () => {
    language.use('ar');
    const { time } = render(AFTERNOON);

    expect(time()?.textContent).toBe('14/12/2026 16:14');
    expect(time()?.getAttribute('dir')).toBe('ltr');
  });

  it('follows the language without reloading', () => {
    const { fixture, time } = render(AFTERNOON);
    const node = time();

    expect(node?.textContent).toBe('14/12/2026 16:14');
    language.use('en');
    fixture.detectChanges();
    expect(time()?.textContent).toBe(`12/14/26, 4:14${NNBSP}PM`);
    language.use('ar');
    fixture.detectChanges();
    expect(time()?.textContent).toBe('14/12/2026 16:14');
    // Le meme <time> : l'affichage est mis a jour, pas recree.
    expect(time()).toBe(node);
  });

  it('follows the value and the mode', () => {
    const { fixture, time } = render('2027-07-10', 'date');
    language.use('ar');
    fixture.detectChanges();
    expect(time()?.textContent).toBe('10/07/2027');

    fixture.componentInstance.value.set('2026-03-05T09:07:00');
    fixture.componentInstance.mode.set('dateTime');
    fixture.detectChanges();
    expect(time()?.textContent).toBe('05/03/2026 09:07');
  });

  it.each([null, undefined, '', 'abc'])('shows a dash, and no <time>, for %j', (value) => {
    const { el, time } = render(value);

    expect(time()).toBeNull();
    expect(el.querySelector('p')?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
      `avant ${NO_DATE} apres`,
    );
  });

  it('keeps the date in its place in the line, between the surrounding words', () => {
    language.use('ar');
    const { el } = render(AFTERNOON);

    expect(el.querySelector('p')?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
      'avant 14/12/2026 16:14 apres',
    );
  });
});
