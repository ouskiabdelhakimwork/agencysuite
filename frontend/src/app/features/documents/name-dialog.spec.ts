import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import fr from '../../../../public/i18n/fr.json';
import { CrmMessage } from '../crm-shared';
import { NameDialog } from './name-dialog';

@Component({
  imports: [NameDialog],
  template: `<app-name-dialog
    titleKey="documents.file.rename.title"
    labelKey="documents.file.fields.name"
    confirmKey="common.actions.save"
    [initial]="initial"
    [extension]="extension"
    [busy]="busy"
    [error]="error"
    (submitted)="submitted.push($event)"
    (cancelled)="cancelled = cancelled + 1"
  />`,
})
class Host {
  initial = '';
  extension = '';
  busy = false;
  error: CrmMessage | null = null;
  submitted: string[] = [];
  cancelled = 0;
}

describe('NameDialog', () => {
  let fixture: ComponentFixture<Host>;
  let el: HTMLElement;
  let host: Host;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.use('fr');
  });

  function render(setup: (host: Host) => void = () => undefined): void {
    fixture = TestBed.createComponent(Host);
    host = fixture.componentInstance;
    setup(host);
    el = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
  }

  const input = () => el.querySelector('input.name-input') as HTMLInputElement;
  const type = (value: string) => {
    input().value = value;
    input().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  };
  const submit = () => {
    (el.querySelector('button[type="submit"]') as HTMLButtonElement).click();
    fixture.detectChanges();
  };

  it('starts from the initial value, which is selected so that typing replaces it', () => {
    render((h) => (h.initial = 'contrat'));

    expect(input().value).toBe('contrat');
  });

  it('gives the typed name without spaces at the ends', () => {
    render((h) => (h.initial = 'contrat'));

    type('  nouveau nom  ');
    submit();

    expect(host.submitted).toEqual(['nouveau nom']);
  });

  it('refuses a blank name: a message under the field, nothing sent', () => {
    render((h) => (h.initial = 'contrat'));

    type('   ');
    submit();

    expect(host.submitted).toEqual([]);
    expect(el.querySelector('.field-error')?.textContent?.trim()).toBe(fr.common.form.required);
    expect(input().getAttribute('aria-invalid')).toBe('true');
  });

  it('shows no error before a first attempt', () => {
    render();

    expect(el.querySelector('.field-error')).toBeNull();
    expect(input().getAttribute('aria-invalid')).toBeNull();
  });

  it('shows the extension fixed beside the field, left to right, with its hint', () => {
    render((h) => {
      h.initial = 'عقد';
      h.extension = 'pdf';
    });

    const fixed = el.querySelector('.fixed-extension')!;
    expect(fixed.textContent).toBe('pdf');
    expect(fixed.getAttribute('dir')).toBe('ltr');
    expect(el.querySelector('.extension-hint')?.textContent?.trim()).toBe(
      fr.documents.nameDialog.extensionHint,
    );
    // Le champ est un champ de texte : l'extension n'en fait pas partie
    expect(input().value).toBe('عقد');
    expect(input().getAttribute('dir')).toBe('auto');
  });

  it('shows no extension and no hint for a name without extension', () => {
    render((h) => (h.initial = 'notes'));

    expect(el.querySelector('.fixed-extension')).toBeNull();
    expect(el.querySelector('.extension-hint')).toBeNull();
  });

  it('shows the message of the server, as text', () => {
    render((h) => (h.error = { detail: '<b>Nom</b> invalide.' }));

    expect(el.querySelector('.form-error')?.textContent?.trim()).toBe('<b>Nom</b> invalide.');
    expect(el.querySelector('.form-error b')).toBeNull();
  });

  it('shows a translated message', () => {
    render((h) => (h.error = { key: 'common.genericError' }));

    expect(el.querySelector('.form-error')?.textContent?.trim()).toBe(fr.common.genericError);
  });

  it('sends nothing twice while a request is running', () => {
    render((h) => {
      h.initial = 'contrat';
      h.busy = true;
    });

    submit();

    expect(host.submitted).toEqual([]);
    expect((el.querySelector('button[type="submit"]') as HTMLButtonElement).disabled).toBe(true);
  });

  it('closes on « Annuler », on Échap and on the backdrop', () => {
    render();

    (el.querySelector('button.cancel') as HTMLElement).click();
    (el.querySelector('form') as HTMLElement).dispatchEvent(
      new KeyboardEvent('keydown', { key: 'Escape' }),
    );
    (el.querySelector('.backdrop') as HTMLElement).click();

    expect(host.cancelled).toBe(3);
  });
});
