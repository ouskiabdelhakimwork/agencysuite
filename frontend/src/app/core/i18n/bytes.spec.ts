import { TestBed } from '@angular/core/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import ar from '../../../../public/i18n/ar.json';
import en from '../../../../public/i18n/en.json';
import fr from '../../../../public/i18n/fr.json';
import { BytesPipe, splitBytes } from './bytes';
import { LanguageService } from './language.service';

describe('splitBytes', () => {
  it.each([
    [0, '0', 'B'],
    [1, '1', 'B'],
    [1023, '1,023', 'B'],
    [1024, '1', 'KB'],
    [1536, '1.5', 'KB'],
    [10 * 1024, '10', 'KB'],
    [120.3 * 1024, '120', 'KB'],
    [25 * 1024 * 1024, '25', 'MB'],
    [1.5 * 1024 * 1024, '1.5', 'MB'],
    [5 * 1024 ** 3, '5', 'GB'],
    [2 * 1024 ** 4, '2', 'TB'],
  ])('writes %d bytes as %s %s in English', (bytes, value, unit) => {
    expect(splitBytes(bytes, 'en')).toEqual({ value, unit });
  });

  it('moves to the next unit when the rounded value reaches 1024', () => {
    expect(splitBytes(1024 * 1024 - 1, 'en')).toEqual({ value: '1', unit: 'MB' });
  });

  it('uses the French decimal comma and keeps Latin digits in Arabic', () => {
    expect(splitBytes(1536, 'fr')).toEqual({ value: '1,5', unit: 'KB' });
    expect(splitBytes(1536, 'ar')).toEqual({ value: '1.5', unit: 'KB' });
    expect(splitBytes(1536, 'ar').value).toMatch(/^[0-9.]+$/);
  });

  it('never shows a negative size', () => {
    expect(splitBytes(-5, 'en')).toEqual({ value: '0', unit: 'B' });
  });
});

describe('BytesPipe', () => {
  let pipe: BytesPipe;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideTranslateService({ fallbackLang: 'fr' })],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('ar', ar);
    translate.setTranslation('en', en);
    pipe = TestBed.runInInjectionContext(() => new BytesPipe());
  });

  it.each([
    ['fr', '1,5 Ko'],
    ['en', '1.5 KB'],
    ['ar', `1.5 ${ar.common.units.KB}`],
  ])('follows the current language (%s)', (code, expected) => {
    TestBed.inject(LanguageService).use(code);
    expect(pipe.transform(1536)).toBe(expected);
  });

  it('shows a dash for a missing size', () => {
    expect(pipe.transform(null)).toBe('—');
    expect(pipe.transform(undefined)).toBe('—');
    expect(pipe.transform(Number.NaN)).toBe('—');
  });
});
