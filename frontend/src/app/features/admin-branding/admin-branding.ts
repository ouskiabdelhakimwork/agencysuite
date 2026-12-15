import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  DOCUMENT,
  ElementRef,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable, firstValueFrom } from 'rxjs';
import { BrandingApi, BrandingResponse } from '../../core/api/branding-api';
import { BrandColors, brandTheme } from '../../core/branding/brand-theme';
import {
  isReadableOnWhite,
  normalizeBrandColor,
  textColorOn,
} from '../../core/branding/brand-colors';
import { BrandingService } from '../../core/branding/branding.service';
import { problemCode, problemDetail } from '../../core/http/problem';
import { serverFieldErrors, validationKey } from '../../core/http/server-errors';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { LOGO_INPUT_ACCEPT, LogoRefusal, checkLogoFile } from './logo-rules';

type LoadState = 'loading' | 'ready' | 'error';
type ColorField = 'primary' | 'secondary';
type Confirmation = 'removeLogo' | 'resetColors';

/** Message : clé de traduction, ou `detail` déjà traduit par le serveur. */
interface Message {
  readonly key?: string;
  readonly detail?: string;
}

interface Notice {
  readonly kind: 'success' | 'error';
  readonly message: Message;
}

const GENERIC_ERROR: Message = { key: 'common.genericError' };
const REFUSAL_KEYS: Readonly<Record<LogoRefusal, string>> = {
  type: 'admin.branding.logo.errors.type',
  empty: 'admin.branding.logo.errors.empty',
  tooLarge: 'admin.branding.logo.errors.tooLarge',
};
const TOO_LIGHT_CODE = 'brand-color-too-light';
const COLOR_FIELDS: readonly ColorField[] = ['primary', 'secondary'];

function errorMessage(error: unknown): Message {
  const detail = problemDetail(error);
  return detail ? { detail } : GENERIC_ERROR;
}

/**
 * Écran « Identité visuelle » (US-108, permission `settings.manage`) : logo de l'agence et deux
 * couleurs, avec un aperçu en direct. Les contrôles d'ici (type et taille du logo, couleur
 * principale trop claire) épargnent un aller-retour ; le serveur reste la référence et son message
 * traduit s'affiche en cas de refus. Un enregistrement s'applique tout de suite à l'interface
 * (BrandingService) ; les autres utilisateurs le voient à leur prochain chargement.
 */
@Component({
  selector: 'app-admin-branding',
  imports: [NgTemplateOutlet, TranslatePipe, ConfirmDialog],
  templateUrl: './admin-branding.html',
  styleUrls: ['../admin-page.scss', './admin-branding.scss'],
})
export class AdminBranding {
  private readonly api = inject(BrandingApi);
  private readonly branding = inject(BrandingService);
  private readonly root = inject(DOCUMENT).documentElement;
  private readonly fileInput = viewChild<ElementRef<HTMLInputElement>>('fileInput');

  protected readonly colorFields = COLOR_FIELDS;
  protected readonly logoAccept = LOGO_INPUT_ACCEPT;

  protected readonly state = signal<LoadState>('loading');
  /** Un enregistrement est en cours : les contrôles sont désactivés. */
  protected readonly busy = signal(false);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly logoError = signal<Message | null>(null);
  protected readonly colorsError = signal<Message | null>(null);
  protected readonly confirmation = signal<Confirmation | null>(null);

  protected readonly logoUrl = this.branding.logoUrl;
  protected readonly logoStatus = this.branding.logoStatus;
  protected readonly hasLogo = computed(() => this.branding.branding()?.logoVersion != null);
  protected readonly agencyHasColors = computed(() => this.branding.branding()?.primary != null);

  /** Contenu des champs `#RRGGBB`, tel que saisi. */
  private readonly texts = { primary: signal(''), secondary: signal('') };
  private readonly touched = { primary: signal(false), secondary: signal(false) };
  /** Refus du serveur sur un champ (code de validation, ou « trop claire »), levé dès que le champ change. */
  private readonly serverIssues = {
    primary: signal<string | null>(null),
    secondary: signal<string | null>(null),
  };
  /** Couleurs enregistrées (ou celles du thème du produit) : pour savoir si le formulaire a changé. */
  private readonly baseline = signal<{ primary: string; secondary: string } | null>(null);

  /** Dernières couleurs valides saisies : l'aperçu ne clignote pas pendant la frappe. */
  private readonly lastValid = { primary: signal(''), secondary: signal('') };

  /** Variables CSS de l'aperçu : les mêmes que celles de l'interface, calculées par la même fonction. */
  protected readonly previewStyle = computed<Record<string, string>>(() => {
    const [primary, secondary] = [this.lastValid.primary(), this.lastValid.secondary()];
    if (primary === '' || secondary === '') {
      return {};
    }
    const colors: BrandColors = {
      primary,
      primaryText: textColorOn(primary),
      secondary,
      secondaryText: textColorOn(secondary),
    };
    const theme = brandTheme(colors);
    const style: Record<string, string> = {};
    for (const [name, value] of Object.entries(theme)) {
      if (value !== undefined) {
        style[name] = value;
      }
    }
    return style;
  });

  /** Le formulaire diffère des couleurs enregistrées (ou du thème du produit). */
  protected readonly dirty = computed(() => {
    const base = this.baseline();
    const [primary, secondary] = COLOR_FIELDS.map(
      (field) => normalizeBrandColor(this.texts[field]()) ?? '',
    );
    return base !== null && (primary !== base.primary || secondary !== base.secondary);
  });

  protected readonly canSave = computed(
    () =>
      !this.busy() &&
      this.dirty() &&
      COLOR_FIELDS.every((field) => this.isValid(field) && this.serverIssues[field]() === null),
  );

  constructor() {
    void this.load();
  }

  // --- Chargement ----------------------------------------------------------------------------

  protected async load(): Promise<void> {
    this.state.set('loading');
    const loaded = await this.branding.load();
    if (loaded) {
      this.fill(this.branding.branding());
    }
    this.state.set(loaded ? 'ready' : 'error');
  }

  /**
   * Remplit le formulaire : les couleurs de l'agence, sinon celles du thème du produit, lues sur
   * `<html>` (aucune couleur d'agence n'y est appliquée dans ce cas).
   */
  private fill(branding: BrandingResponse | null): void {
    const primary = branding?.primary ?? this.productColor('--brand-primary');
    const secondary = branding?.secondary ?? this.productColor('--brand-secondary');
    this.baseline.set({ primary, secondary });
    this.setColors(primary, secondary);
  }

  private productColor(variable: string): string {
    const value = getComputedStyle(this.root).getPropertyValue(variable).trim();
    return normalizeBrandColor(value) ?? '';
  }

  private setColors(primary: string, secondary: string): void {
    this.setText('primary', primary);
    this.setText('secondary', secondary);
    for (const field of COLOR_FIELDS) {
      this.touched[field].set(false);
      this.serverIssues[field].set(null);
    }
  }

  // --- Couleurs : saisie, contrôles, aperçu ------------------------------------------------------

  protected text(field: ColorField): string {
    return this.texts[field]();
  }

  /** Valeur du sélecteur de couleur : la dernière couleur valide (le sélecteur n'accepte que `#rrggbb`). */
  protected swatch(field: ColorField): string {
    return this.lastValid[field]().toLowerCase() || '#000000';
  }

  protected onType(field: ColorField, event: Event): void {
    this.setText(field, (event.target as HTMLInputElement).value.trim());
  }

  protected onPick(field: ColorField, event: Event): void {
    this.touched[field].set(true);
    this.setText(field, (event.target as HTMLInputElement).value.toUpperCase());
  }

  protected touch(field: ColorField): void {
    this.touched[field].set(true);
  }

  /** Entrée dans un champ : même chemin que le bouton « Enregistrer ». */
  protected onSubmit(event: Event): void {
    event.preventDefault();
    void this.saveColors();
  }

  private setText(field: ColorField, value: string): void {
    this.texts[field].set(value);
    this.serverIssues[field].set(null);
    this.colorsError.set(null);
    const normalized = normalizeBrandColor(value);
    if (normalized !== null) {
      this.lastValid[field].set(normalized);
    }
  }

  private isValid(field: ColorField): boolean {
    const color = normalizeBrandColor(this.texts[field]());
    return color !== null && (field !== 'primary' || isReadableOnWhite(color));
  }

  /**
   * Clé de traduction du message d'un champ, ou null : le refus du serveur, sinon le contrôle d'ici
   * (format, puis couleur principale trop claire, avec le même calcul que le serveur).
   */
  protected issue(field: ColorField): string | null {
    const server = this.serverIssues[field]();
    if (server !== null) {
      return server === TOO_LIGHT_CODE
        ? 'admin.branding.colors.errors.primaryTooLight'
        : validationKey(server);
    }
    const text = this.texts[field]();
    if (text === '') {
      return this.touched[field]() ? 'common.validation.REQUIRED' : null;
    }
    const color = normalizeBrandColor(text);
    if (color === null) {
      return 'admin.branding.colors.errors.invalid';
    }
    return field === 'primary' && !isReadableOnWhite(color)
      ? 'admin.branding.colors.errors.primaryTooLight'
      : null;
  }

  protected async saveColors(): Promise<void> {
    if (!this.canSave()) {
      return;
    }
    const primary = normalizeBrandColor(this.texts.primary());
    const secondary = normalizeBrandColor(this.texts.secondary());
    await this.updateColors(this.api.putColors(primary, secondary), 'admin.branding.colors.saved');
  }

  protected askResetColors(): void {
    this.confirmation.set('resetColors');
  }

  private async updateColors(call: Observable<BrandingResponse>, savedKey: string): Promise<void> {
    this.colorsError.set(null);
    this.notice.set(null);
    this.busy.set(true);
    try {
      const response = await firstValueFrom(call);
      this.branding.apply(response);
      this.fill(response);
      this.notice.set({ kind: 'success', message: { key: savedKey } });
    } catch (error) {
      this.showColorsError(error);
    } finally {
      this.busy.set(false);
    }
  }

  /** Refus du serveur : au champ concerné quand il le nomme, sinon un message général. */
  private showColorsError(error: unknown): void {
    if (problemCode(error) === TOO_LIGHT_CODE) {
      this.serverIssues.primary.set(TOO_LIGHT_CODE);
      return;
    }
    const fields = serverFieldErrors(error);
    let attached = false;
    for (const entry of fields ?? []) {
      if (entry.field === 'primary' || entry.field === 'secondary') {
        this.serverIssues[entry.field].set(entry.code);
        this.touched[entry.field].set(true);
        attached = true;
      }
    }
    if (!attached) {
      this.colorsError.set(errorMessage(error));
    }
  }

  // --- Logo ----------------------------------------------------------------------------------

  protected chooseFile(): void {
    this.fileInput()?.nativeElement.click();
  }

  protected async onFile(event: Event): Promise<void> {
    const input = event.target as HTMLInputElement;
    const file = input.files?.item(0) ?? null;
    // Le même fichier doit pouvoir être choisi de nouveau (après un refus ou une correction).
    input.value = '';
    if (file === null) {
      return;
    }
    this.notice.set(null);
    const refusal = checkLogoFile(file);
    if (refusal !== null) {
      this.logoError.set({ key: REFUSAL_KEYS[refusal] });
      return;
    }
    this.logoError.set(null);
    this.busy.set(true);
    try {
      this.branding.apply(await firstValueFrom(this.api.putLogo(file)));
      this.notice.set({ kind: 'success', message: { key: 'admin.branding.logo.saved' } });
    } catch (error) {
      this.logoError.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected askRemoveLogo(): void {
    this.confirmation.set('removeLogo');
  }

  private async removeLogo(): Promise<void> {
    this.logoError.set(null);
    this.notice.set(null);
    this.busy.set(true);
    try {
      await firstValueFrom(this.api.deleteLogo());
      const current = this.branding.branding();
      if (current !== null) {
        this.branding.apply({ ...current, logoVersion: null });
      } else {
        await this.branding.load();
      }
      this.notice.set({ kind: 'success', message: { key: 'admin.branding.logo.removed' } });
    } catch (error) {
      this.logoError.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  // --- Confirmation et messages ------------------------------------------------------------------

  protected confirm(): void {
    const pending = this.confirmation();
    this.confirmation.set(null);
    if (pending === 'removeLogo') {
      void this.removeLogo();
    } else if (pending === 'resetColors') {
      void this.updateColors(this.api.putColors(null, null), 'admin.branding.colors.resetDone');
    }
  }

  protected cancelConfirmation(): void {
    this.confirmation.set(null);
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }
}
