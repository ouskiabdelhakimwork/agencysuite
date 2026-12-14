import { NgTemplateOutlet } from '@angular/common';
import {
  Component,
  ElementRef,
  afterNextRender,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { FolderResponse, SYSTEM_FOLDER_KEYS } from '../../core/api/files-api';
import { FileName } from '../../core/ui/file-name';
import { CrmMessage, enumKey } from '../crm-shared';

/** Profondeur maximale des dossiers : le fil de navigation s'arrete la (le serveur refuse au-dela de 5). */
const MAX_DEPTH = 5;

/**
 * Dialogue de choix d'un dossier d'arrivee, avec la meme navigation « chemin + liste » que l'ecran : le fil
 * de navigation (cliquable), les sous-dossiers du dossier ouvert, et « Deplacer ici ». Limite a l'espace
 * courant : seuls les dossiers recus dans `folders` (ceux de l'espace) sont proposes ; ceux du dossier deplace
 * (lui-meme et son contenu) en sont exclus par `excluded`. Le serveur reste la reference (cycle, profondeur,
 * dossier sensible, nom deja pris) : son refus arrive par `error` et s'affiche dans le dialogue.
 */
@Component({
  selector: 'app-folder-picker',
  imports: [NgTemplateOutlet, TranslatePipe, FileName],
  template: `
    <div class="backdrop" (click)="cancelled.emit()"></div>
    <div
      class="dialog folder-picker"
      role="dialog"
      aria-modal="true"
      aria-labelledby="folder-picker-title"
      (keydown.escape)="cancelled.emit()"
    >
      <h2 id="folder-picker-title" class="title">{{ titleKey() | translate }}</h2>
      <p class="subject">
        @if (subjectIsFile()) {
          <app-file-name [name]="subject()" />
        } @else {
          <bdi>{{ subject() }}</bdi>
        }
      </p>

      <nav class="breadcrumb picker-path" [attr.aria-label]="'documents.path' | translate">
        <ol>
          @for (crumb of crumbs(); track crumb?.id ?? 'root'; let last = $last) {
            <li>
              @if (last) {
                <span class="crumb-current" aria-current="page">
                  <ng-container *ngTemplateOutlet="label; context: { $implicit: crumb }" />
                </span>
              } @else {
                <button type="button" class="crumb-link" (click)="open(crumb?.id ?? null)">
                  <ng-container *ngTemplateOutlet="label; context: { $implicit: crumb }" />
                </button>
              }
            </li>
          }
        </ol>
      </nav>

      @if (children().length > 0) {
        <ul class="picker-list" [attr.aria-label]="'documents.folders' | translate">
          @for (f of children(); track f.id) {
            <li>
              <button
                type="button"
                class="picker-folder"
                [attr.data-folder]="f.id"
                (click)="open(f.id)"
              >
                <ng-container *ngTemplateOutlet="label; context: { $implicit: f }" />
              </button>
            </li>
          }
        </ul>
      } @else {
        <p class="picker-empty">{{ 'documents.picker.empty' | translate }}</p>
      }

      @if (here() === current() && canPickHere()) {
        <p class="picker-hint">{{ 'documents.picker.alreadyHere' | translate }}</p>
      } @else if (!canPickHere()) {
        <p class="picker-hint">{{ 'documents.picker.chooseFolder' | translate }}</p>
      }
      @if (error(); as e) {
        <p class="form-error" role="alert">
          @if (e.detail) {
            {{ e.detail }}
          } @else {
            {{ e.key ?? '' | translate: e.params }}
          }
        </p>
      }
      <div class="buttons">
        <button type="button" class="cancel" (click)="cancelled.emit()">
          {{ 'common.cancel' | translate }}
        </button>
        <button
          type="button"
          class="primary confirm"
          [disabled]="busy() || !canPickHere() || here() === current()"
          (click)="picked.emit(here())"
        >
          {{ 'documents.picker.here' | translate }}
        </button>
      </div>
    </div>

    <ng-template #label let-folder>
      @if (folder === null) {
        {{ 'documents.workspace.' + workspaceType() | translate }}
      } @else if (folder.systemKey) {
        {{ systemFolderKey(folder.systemKey) | translate }}
      } @else {
        <bdi>{{ folder.name }}</bdi>
      }
    </ng-template>
  `,
  styles: `
    .subject {
      margin-block: 0 0.75rem;
      font-weight: 600;
    }
    .picker-path {
      margin-block-end: 0.75rem;
    }
    .crumb-link {
      padding: 0;
      border: 0;
      background: none;
      color: var(--text-muted);
      font: inherit;
      text-decoration: underline;
      cursor: pointer;
    }
    .crumb-current {
      font-weight: 600;
    }
    .picker-list {
      display: grid;
      gap: 0.375rem;
      margin: 0 0 0.75rem;
      padding: 0;
      list-style: none;
      max-block-size: 40vh;
      overflow-y: auto;
    }
    .picker-folder {
      inline-size: 100%;
      justify-content: flex-start;
      text-align: start;
      overflow-wrap: anywhere;
    }
    .picker-empty,
    .picker-hint {
      margin-block: 0 0.75rem;
      color: var(--text-muted);
      font-size: 0.875rem;
    }
    .buttons {
      margin-block-start: 1rem;
    }
  `,
})
export class FolderPicker {
  readonly titleKey = input.required<string>();
  /** Nom de ce que l'on deplace : un fichier (nom et extension a part) ou un dossier. */
  readonly subject = input.required<string>();
  readonly subjectIsFile = input(false);
  /** Type d'espace, pour nommer la racine (« Documents du client »...). */
  readonly workspaceType = input.required<string>();
  /** Tous les dossiers de l'espace, a plat (avec `parentId`). */
  readonly folders = input.required<readonly FolderResponse[]>();
  /** Dossiers qu'on ne propose pas : le dossier deplace et tout ce qu'il contient. */
  readonly excluded = input<ReadonlySet<string>>(new Set());
  /** Emplacement actuel (dossier du fichier, parent du dossier ; nul : racine) : « Deplacer ici » y est inactif. */
  readonly current = input<string | null>(null);
  /** La racine de l'espace est un arrivee valide (un dossier, pas un fichier). */
  readonly allowRoot = input(false);
  readonly busy = input(false);
  readonly error = input<CrmMessage | null>(null);

  /** Dossier choisi ; nul : la racine de l'espace. */
  readonly picked = output<string | null>();
  readonly cancelled = output<void>();

  protected readonly systemFolderKey = (key: string | null): string =>
    enumKey('documents.systemFolder', SYSTEM_FOLDER_KEYS, key);

  /** Dossier ouvert dans le dialogue ; nul : la racine. */
  protected readonly here = signal<string | null>(null);

  private readonly visible = computed(() =>
    this.folders().filter((folder) => !this.excluded().has(folder.id)),
  );

  protected readonly children = computed(() =>
    this.visible().filter((folder) => folder.parentId === this.here()),
  );

  /** Racine, puis chaque dossier jusqu'a celui qui est ouvert. */
  protected readonly crumbs = computed<readonly (FolderResponse | null)[]>(() => {
    const byId = new Map(this.folders().map((folder) => [folder.id, folder]));
    const path: FolderResponse[] = [];
    let folder = this.here() === null ? null : (byId.get(this.here() as string) ?? null);
    while (folder && path.length < MAX_DEPTH) {
      path.unshift(folder);
      folder = folder.parentId ? (byId.get(folder.parentId) ?? null) : null;
    }
    return [null, ...path];
  });

  protected readonly canPickHere = computed(() => this.here() !== null || this.allowRoot());

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef);
    afterNextRender(() => host.nativeElement.querySelector<HTMLButtonElement>('.cancel')?.focus());
  }

  protected open(id: string | null): void {
    this.here.set(id);
  }
}
