import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import fr from '../../../../public/i18n/fr.json';
import { FolderResponse } from '../../core/api/files-api';
import { CrmMessage } from '../crm-shared';
import { FolderPicker } from './folder-picker';

const ID = (n: number) => `0190a1b2-0000-7000-8000-${String(n).padStart(12, '0')}`;
function folder(n: number, name: string, over: Partial<FolderResponse> = {}): FolderResponse {
  return {
    id: ID(n),
    parentId: null,
    name,
    systemKey: null,
    sensitive: false,
    version: 0,
    ...over,
  };
}

const FOLDERS = [
  folder(1, 'CONTRACTS', { systemKey: 'CONTRACTS' }),
  folder(2, 'MISC', { systemKey: 'MISC' }),
  folder(3, 'Séminaire', { parentId: ID(2) }),
  folder(4, 'Photos', { parentId: ID(3) }),
  folder(5, 'مستندات'),
];

@Component({
  imports: [FolderPicker],
  template: `<app-folder-picker
    titleKey="documents.file.move.title"
    [subject]="subject"
    [subjectIsFile]="isFile"
    workspaceType="customer"
    [folders]="folders"
    [excluded]="excluded"
    [current]="current"
    [allowRoot]="allowRoot"
    [busy]="busy"
    [error]="error"
    (picked)="picked.push($event)"
    (cancelled)="cancelled = cancelled + 1"
  />`,
})
class Host {
  subject = 'contrat.pdf';
  isFile = true;
  folders = FOLDERS;
  excluded: ReadonlySet<string> = new Set();
  current: string | null = ID(1);
  allowRoot = false;
  busy = false;
  error: CrmMessage | null = null;
  picked: (string | null)[] = [];
  cancelled = 0;
}

describe('FolderPicker', () => {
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

  const names = () =>
    Array.from(el.querySelectorAll('.picker-folder')).map((b) => b.textContent?.trim());
  const open = (n: number) => {
    (el.querySelector(`.picker-folder[data-folder="${ID(n)}"]`) as HTMLElement).click();
    fixture.detectChanges();
  };
  const here = () => el.querySelector('button.confirm') as HTMLButtonElement;
  const crumbs = () =>
    Array.from(el.querySelectorAll('.picker-path li')).map((li) => li.textContent?.trim());

  it('lists the root folders of the space, the standard ones by their translated name', () => {
    render();

    expect(names()).toEqual([
      fr.documents.systemFolder.CONTRACTS,
      fr.documents.systemFolder.MISC,
      'مستندات',
    ]);
    expect(crumbs()).toEqual([fr.documents.workspace.customer]);
  });

  it('goes down by the list and up by the path', () => {
    render();

    open(2);
    expect(names()).toEqual(['Séminaire']);
    open(3);
    expect(names()).toEqual(['Photos']);
    expect(crumbs()).toEqual([
      fr.documents.workspace.customer,
      fr.documents.systemFolder.MISC,
      'Séminaire',
    ]);

    (el.querySelectorAll('.picker-path button.crumb-link')[1] as HTMLElement).click();
    fixture.detectChanges();
    expect(names()).toEqual(['Séminaire']);
  });

  it('says that there is no sub-folder in a folder that has none', () => {
    render();

    open(5);

    expect(el.querySelector('.picker-empty')?.textContent?.trim()).toBe(fr.documents.picker.empty);
  });

  it('hides the excluded folders and everything inside them', () => {
    render((h) => {
      h.excluded = new Set([ID(3), ID(4)]);
      h.allowRoot = true;
    });

    open(2);

    expect(names()).toEqual([]);
  });

  it('refuses the root for a file, and the current folder for anything', () => {
    render();

    expect(here().disabled).toBe(true);
    expect(el.querySelector('.picker-hint')?.textContent?.trim()).toBe(
      fr.documents.picker.chooseFolder,
    );

    open(1);
    expect(here().disabled).toBe(true);
    expect(el.querySelector('.picker-hint')?.textContent?.trim()).toBe(
      fr.documents.picker.alreadyHere,
    );

    // Un autre dossier : « Deplacer ici » devient possible
    (el.querySelector('.picker-path button.crumb-link') as HTMLElement).click();
    fixture.detectChanges();
    open(5);
    expect(here().disabled).toBe(false);
  });

  it('gives the chosen folder', () => {
    render();

    open(2);
    open(3);
    here().click();

    expect(host.picked).toEqual([ID(3)]);
  });

  it('offers the root of the space for a folder, and gives null for it', () => {
    render((h) => {
      h.isFile = false;
      h.subject = 'Séminaire';
      h.allowRoot = true;
      h.current = ID(2);
    });

    expect(here().disabled).toBe(false);
    here().click();

    expect(host.picked).toEqual([null]);
  });

  it('shows what is moved: a file with its extension apart, a folder as isolated text', () => {
    render((h) => (h.subject = 'عقد.pdf'));
    expect(el.querySelector('.subject .file-stem')?.textContent).toBe('عقد');
    expect(el.querySelector('.subject .file-ext')?.textContent).toBe('pdf');
    fixture.destroy();

    render((h) => {
      h.isFile = false;
      h.subject = 'Séminaire';
    });
    expect(el.querySelector('.subject bdi')?.textContent).toBe('Séminaire');
    expect(el.querySelector('.subject .file-ext')).toBeNull();
  });

  it('shows the message of the server, and cannot be confirmed twice while it runs', () => {
    render((h) => {
      h.error = { detail: 'Ce dossier est trop profond.' };
      h.busy = true;
    });
    open(5);

    expect(el.querySelector('.form-error')?.textContent?.trim()).toBe(
      'Ce dossier est trop profond.',
    );
    expect(here().disabled).toBe(true);
  });

  it('shows the names of folders as text, never as HTML', () => {
    render((h) => (h.folders = [folder(9, '<img src=x onerror=alert(1)>')]));

    expect(el.querySelector('.picker-folder img')).toBeNull();
    expect(names()).toEqual(['<img src=x onerror=alert(1)>']);
  });

  it('closes on « Annuler » and on Échap', () => {
    render();

    (el.querySelector('button.cancel') as HTMLElement).click();
    (el.querySelector('.folder-picker') as HTMLElement).dispatchEvent(
      new KeyboardEvent('keydown', { key: 'Escape' }),
    );

    expect(host.cancelled).toBe(2);
  });
});
