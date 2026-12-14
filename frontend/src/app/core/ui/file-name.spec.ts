import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FileName, splitFileName } from './file-name';

describe('splitFileName', () => {
  it.each([
    // [nom complet, nom sans extension, extension]
    ['contrat.pdf', 'contrat', 'pdf'],
    ['عقد الرحلة.pdf', 'عقد الرحلة', 'pdf'],
    ['Contrat مراكش 2026.docx', 'Contrat مراكش 2026', 'docx'],
    ['عقد.PDF', 'عقد', 'PDF'],
    ['contrat.v2.pdf', 'contrat.v2', 'pdf'],
    ['تقرير.نهائي.xlsx', 'تقرير.نهائي', 'xlsx'],
    ['photo (2).jpeg', 'photo (2)', 'jpeg'],
  ])('splits %s at the last dot', (name, stem, extension) => {
    expect(splitFileName(name)).toEqual({ stem, extension });
  });

  it.each([
    ['sans-extension', 'a name without any dot'],
    ['عقد', 'an Arabic name without any dot'],
    ['.profil', 'a name whose only dot is the first character'],
    ['rapport.', 'a name ending with a dot'],
    ['Dr. Karim', 'a dot followed by words, not an extension'],
    ['', 'an empty name'],
  ])('keeps %j whole: %s', (name) => {
    expect(splitFileName(name)).toEqual({ stem: name, extension: '' });
  });
});

@Component({
  imports: [FileName],
  template: `<app-file-name [name]="name" />`,
})
class Host {
  name = 'contrat.pdf';
}

describe('FileName', () => {
  function render(name: string): HTMLElement {
    const fixture = TestBed.createComponent(Host);
    fixture.componentInstance.name = name;
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  const stem = (el: HTMLElement) => el.querySelector('.file-stem');
  const ext = (el: HTMLElement) => el.querySelector('.file-ext');

  it('shows the name without extension in a <bdi> and the extension apart, left to right', () => {
    const el = render('عقد الرحلة.pdf');

    expect(stem(el)?.tagName).toBe('BDI');
    expect(stem(el)?.textContent).toBe('عقد الرحلة');
    expect(ext(el)?.textContent).toBe('pdf');
    expect(ext(el)?.getAttribute('dir')).toBe('ltr');
    // Jamais « pdf.عقد » : le point n'est plus dans le texte du nom
    expect(el.textContent).not.toContain('.');
  });

  it('handles a Latin name, a mixed name and a double dot', () => {
    expect(stem(render('passeport.pdf'))?.textContent).toBe('passeport');
    expect(stem(render('Visa تأشيرة.jpg'))?.textContent).toBe('Visa تأشيرة');

    const el = render('contrat.v2.pdf');
    expect(stem(el)?.textContent).toBe('contrat.v2');
    expect(ext(el)?.textContent).toBe('pdf');
  });

  it('shows a file without extension with its name alone, no empty label', () => {
    const el = render('notes');

    expect(stem(el)?.textContent).toBe('notes');
    expect(ext(el)).toBeNull();
  });

  it('keeps the full name in aria-label and in the tooltip, and hides the pieces from readers', () => {
    const el = render('عقد.pdf');
    const group = el.querySelector('.file-label') as HTMLElement;

    expect(group.getAttribute('aria-label')).toBe('عقد.pdf');
    expect(group.getAttribute('title')).toBe('عقد.pdf');
    expect(group.getAttribute('role')).toBe('group');
    expect(stem(el)?.getAttribute('aria-hidden')).toBe('true');
    expect(ext(el)?.getAttribute('aria-hidden')).toBe('true');
  });

  it('is text only: markup in a name is never interpreted', () => {
    const el = render('<img src=x onerror=alert(1)>.pdf');

    expect(el.querySelector('img')).toBeNull();
    expect(stem(el)?.textContent).toBe('<img src=x onerror=alert(1)>');
  });
});
