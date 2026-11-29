import { Component, computed, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { AbstractControl } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { map, startWith, switchMap } from 'rxjs';

interface FieldMessage {
  readonly key: string;
  readonly params?: Readonly<Record<string, unknown>>;
}

/**
 * Message d'erreur traduit d'un champ de formulaire, affiche une fois le champ touche :
 * obligatoire, longueur maximale, e-mail ; toute autre erreur (format, date...) prend
 * `invalidKey`.
 */
@Component({
  selector: 'app-field-error',
  imports: [TranslatePipe],
  template: `
    @if (message(); as m) {
      <span class="field-error">{{ m.key | translate: m.params }}</span>
    }
  `,
  styles: `
    .field-error {
      color: var(--color-danger);
      font-size: 0.875rem;
    }
  `,
})
export class FieldError {
  readonly control = input.required<AbstractControl>();
  readonly invalidKey = input('common.form.invalid');

  /**
   * Les composants sont OnPush par defaut (Angular 22) et l'etat d'un controle (touche, valide,
   * erreurs) se lit hors suivi des signaux : on suit ses evenements (saisie, statut, touche),
   * un numero different a chaque evenement pour recalculer le message.
   */
  private readonly revision = toSignal(
    toObservable(this.control).pipe(
      switchMap((control) => control.events.pipe(startWith(null))),
      map((_, index) => index),
    ),
    { initialValue: -1 },
  );

  protected readonly message = computed<FieldMessage | null>(() => {
    this.revision();
    const control = this.control();
    if (!control.touched || control.valid || !control.errors) {
      return null;
    }
    if (control.hasError('required')) {
      return { key: 'common.form.required' };
    }
    const maxLength = control.getError('maxlength') as { requiredLength: number } | null;
    if (maxLength) {
      return { key: 'common.form.maxLength', params: { max: maxLength.requiredLength } };
    }
    if (control.hasError('email')) {
      return { key: 'common.form.email' };
    }
    return { key: this.invalidKey() };
  });
}
