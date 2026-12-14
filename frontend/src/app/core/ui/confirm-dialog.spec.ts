import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideTranslateService, TranslateService } from '@ngx-translate/core';
import { ConfirmDialog } from './confirm-dialog';

@Component({
  imports: [ConfirmDialog],
  template: `<app-confirm-dialog
    titleKey="t"
    messageKey="m"
    confirmKey="c"
    [subject]="subject"
    [subjectIsFile]="isFile"
    [cancelKey]="cancelKey"
  />`,
})
class Host {
  subject: string | null = null;
  isFile = false;
  cancelKey = 'common.cancel';
}

describe('ConfirmDialog subject', () => {
  function render(
    subject: string | null,
    isFile: boolean,
    cancelKey = 'common.cancel',
  ): HTMLElement {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', {
      t: 'Titre',
      m: 'Message',
      c: 'Confirmer',
      stay: 'Rester ici',
      common: { cancel: 'Annuler' },
    });
    translate.use('fr');
    const fixture = TestBed.createComponent(Host);
    fixture.componentInstance.subject = subject;
    fixture.componentInstance.isFile = isFile;
    fixture.componentInstance.cancelKey = cancelKey;
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows a plain subject in a <bdi>', () => {
    const el = render('Séminaire 2026', false);

    expect(el.querySelector('.subject bdi')?.textContent).toBe('Séminaire 2026');
    expect(el.querySelector('app-file-name')).toBeNull();
  });

  it('shows a file subject with its extension apart, so an Arabic name is not reversed', () => {
    const el = render('عقد الرحلة.pdf', true);

    expect(el.querySelector('.subject .file-stem')?.textContent).toBe('عقد الرحلة');
    expect(el.querySelector('.subject .file-ext')?.textContent).toBe('pdf');
    expect(el.querySelector('.subject .file-ext')?.getAttribute('dir')).toBe('ltr');
  });

  it('shows no subject line without a subject', () => {
    expect(render(null, false).querySelector('.subject')).toBeNull();
  });

  it('labels the button that closes without acting « Annuler » by default, or with the given key', () => {
    expect(render(null, false).querySelector('button.cancel')?.textContent?.trim()).toBe('Annuler');
  });

  it('takes another label when « Annuler » would be ambiguous', () => {
    expect(render(null, false, 'stay').querySelector('button.cancel')?.textContent?.trim()).toBe(
      'Rester ici',
    );
  });
});
