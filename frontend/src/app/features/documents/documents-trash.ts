import { DatePipe } from '@angular/common';
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PageResponse } from '../../core/api/crm';
import {
  FileResponse,
  FilesApi,
  FolderResponse,
  SYSTEM_FOLDER_KEYS,
  Workspace,
  WorkspaceType,
} from '../../core/api/files-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { BytesPipe } from '../../core/i18n/bytes';
import { LanguageService } from '../../core/i18n/language.service';
import { DATE_TIME_FORMAT } from '../../core/i18n/locale-data';
import { FileName } from '../../core/ui/file-name';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import { OwnerName } from '../../core/ui/owner-name';
import { Pagination } from '../../core/ui/pagination';
import { enumKey, messageNotice, crmError } from '../crm-shared';
import { FILES_MANAGE, isolate } from './documents-shared';

type TrashState = 'loading' | 'ready' | 'error';

/**
 * Corbeille d'un espace de documents : les fichiers supprimes (les plus recents d'abord), avec « Restaurer ».
 * Un fichier y compte dans l'espace utilise jusqu'a sa purge (30 jours). Restaurer : l'auteur du fichier ou la
 * permission files.manage (confort d'affichage : le serveur decide), jamais sur une fiche archivee (consultable
 * seulement). Le message de restauration dit dans quel dossier le fichier est revenu et, si un suffixe a ete
 * ajoute a son nom, qu'il a ete renomme ; il ne reprend jamais le nom du fichier.
 */
@Component({
  selector: 'app-documents-trash',
  imports: [TranslatePipe, DatePipe, BytesPipe, FileName, NoticeBanner, OwnerName, Pagination],
  template: `
    @if (notice(); as n) {
      <app-notice [notice]="n" (closed)="notice.set(null)" />
    }
    <p class="trash-note">{{ 'documents.trash.note' | translate }}</p>

    @switch (state()) {
      @case ('loading') {
        <span class="spinner" role="status" [attr.aria-label]="'common.loading' | translate"></span>
      }
      @case ('error') {
        <div class="load-error" role="alert">
          <span>{{ 'documents.trash.loadError' | translate }}</span>
          <button type="button" class="retry" (click)="load(page())">
            {{ 'common.retry' | translate }}
          </button>
        </div>
      }
      @case ('ready') {
        @if (files(); as result) {
          @if (result.items.length === 0) {
            <p class="empty empty-trash">{{ 'documents.trash.empty' | translate }}</p>
          } @else {
            <div class="table-wrapper">
              <table class="files trash">
                <thead>
                  <tr>
                    <th scope="col">{{ 'documents.columns.name' | translate }}</th>
                    <th scope="col" class="num">{{ 'documents.columns.size' | translate }}</th>
                    <th scope="col">{{ 'documents.trash.deletedOn' | translate }}</th>
                    <th scope="col">{{ 'documents.trash.deletedBy' | translate }}</th>
                    <th scope="col">{{ 'common.list.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (file of result.items; track file.id) {
                    <tr [attr.data-id]="file.id">
                      <td class="name"><app-file-name [name]="file.name" /></td>
                      <td class="num size">
                        <bdi>{{ file.size | bytes }}</bdi>
                      </td>
                      <td class="date">
                        @if (file.deletedAt; as deletedAt) {
                          <bdi>{{ deletedAt | date: dateFormat : undefined : lang() }}</bdi>
                        }
                      </td>
                      <td class="author"><app-owner-name [userId]="file.deletedBy" /></td>
                      <td class="actions">
                        @if (canRestore(file)) {
                          <button
                            type="button"
                            class="restore"
                            [disabled]="restoring().has(file.id)"
                            (click)="restore(file)"
                          >
                            {{ 'common.actions.restore' | translate }}
                            <span class="sr-only"
                              ><bdi>{{ file.name }}</bdi></span
                            >
                          </button>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <app-pagination
              [page]="result.page"
              [totalPages]="result.totalPages"
              [total]="result.totalElements"
              (pageChange)="load($event)"
            />
          }
        }
      }
    }
  `,
  styleUrl: './files-table.scss',
  styles: `
    .trash-note {
      margin-block: 0 1rem;
      color: var(--text-muted);
      font-size: 0.875rem;
    }
    .empty-trash {
      margin-block: 1rem;
    }
  `,
})
export class DocumentsTrash {
  private readonly api = inject(FilesApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly translate = inject(TranslateService);

  readonly type = input.required<WorkspaceType>();
  readonly workspaceId = input<string | null>(null);
  /** Fiche archivee : la corbeille reste consultable, on n'y restaure plus rien. */
  readonly archived = input(false);

  protected readonly dateFormat = DATE_TIME_FORMAT;
  protected readonly lang = computed(() => this.language.current().code);

  protected readonly state = signal<TrashState>('loading');
  protected readonly files = signal<PageResponse<FileResponse> | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly restoring = signal<ReadonlySet<string>>(new Set());
  protected readonly page = computed(() => this.files()?.page ?? 0);

  private readonly workspace = computed<Workspace>(() => ({
    type: this.type(),
    id: this.workspaceId(),
  }));
  private readonly me = computed(() => this.currentUser.profile()?.id ?? null);
  private token = 0;

  constructor() {
    effect(() => {
      this.workspace();
      untracked(() => void this.load(0));
    });
  }

  /** Restaurer : l'auteur du fichier ou files.manage, fiche non archivee (le serveur decide). */
  protected canRestore(file: FileResponse): boolean {
    return !this.archived() && (file.createdBy === this.me() || this.currentUser.has(FILES_MANAGE));
  }

  protected async load(page: number): Promise<void> {
    const token = ++this.token;
    this.state.set('loading');
    try {
      const result = await firstValueFrom(this.api.trash(this.workspace(), { page }));
      if (token === this.token) {
        this.files.set(result);
        this.state.set('ready');
      }
    } catch {
      if (token === this.token) {
        this.state.set('error');
      }
    }
  }

  protected async restore(file: FileResponse): Promise<void> {
    if (this.restoring().has(file.id)) {
      return;
    }
    this.restoring.update((set) => new Set(set).add(file.id));
    try {
      const restored = await firstValueFrom(this.api.restoreFile(file.id));
      this.notice.set({
        kind: 'success',
        key: restored.renamed ? 'documents.trash.restoredRenamed' : 'documents.trash.restored',
        params: { folder: isolate(this.folderLabel(restored.folder)) },
      });
      // Page vide apres la restauration du dernier fichier d'une page > 0 : on recule d'une page
      const current = this.files();
      const last = current !== null && current.items.length === 1 && current.page > 0;
      await this.load(last ? current.page - 1 : this.page());
    } catch (error) {
      this.notice.set(messageNotice(crmError(error)));
    } finally {
      this.restoring.update((set) => {
        const next = new Set(set);
        next.delete(file.id);
        return next;
      });
    }
  }

  /** Nom d'un dossier : la traduction de sa cle pour un dossier type, son nom sinon. */
  private folderLabel(folder: FolderResponse): string {
    return folder.systemKey
      ? this.translate.instant(
          enumKey('documents.systemFolder', SYSTEM_FOLDER_KEYS, folder.systemKey),
        )
      : folder.name;
  }
}
