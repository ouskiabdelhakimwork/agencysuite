import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import {
  Component,
  DOCUMENT,
  DestroyRef,
  ElementRef,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PageResponse, isUuid } from '../../core/api/crm';
import {
  FILE_STATUSES,
  FileResponse,
  FilesApi,
  FolderResponse,
  SYSTEM_FOLDER_KEYS,
  UsageResponse,
  Workspace,
  WorkspaceType,
} from '../../core/api/files-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { readBlobProblem } from '../../core/http/problem';
import { BytesPipe } from '../../core/i18n/bytes';
import { LanguageService } from '../../core/i18n/language.service';
import { DATE_TIME_FORMAT } from '../../core/i18n/locale-data';
import { TeamDirectory } from '../../core/team/team-directory.service';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import { OwnerName } from '../../core/ui/owner-name';
import { Pagination } from '../../core/ui/pagination';
import { CrmMessage, crmError, enumKey, messageNotice, successNotice } from '../crm-shared';
import { AnalysisPoller } from './analysis-poller';
import { saveBlob } from './save-blob';
import { UploadItem, UploadQueue } from './upload-queue';
import { uploadErrorMessage } from './upload-messages';
import { FILE_INPUT_ACCEPT, UploadLimits } from './upload-rules';

/** Autorisation de gestion des fichiers des autres (gerant) : confort d'affichage, le serveur decide. */
export const FILES_MANAGE = 'files.manage';

/** Un element du fil de navigation : la racine de l'espace (`folder` nul) ou un dossier. */
interface Crumb {
  readonly folder: FolderResponse | null;
}

/** Profondeur maximale des dossiers (le serveur refuse au-dela de 5, `folder-too-deep`). */
const MAX_DEPTH = 5;

type SpaceState = 'loading' | 'ready' | 'not-found' | 'error';
type FilesState = 'idle' | 'loading' | 'ready' | 'error';

/** Isole une valeur du sens de lecture environnant (U+2068 ... U+2069) : « 25 Mo » dans une phrase arabe. */
function isolate(text: string): string {
  return `⁨${text}⁩`;
}

function isNotFound(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 404;
}

/**
 * Espace de documents : dossiers et fichiers d'une fiche client, d'une fiche voyageur, ou de l'agence.
 * Un seul composant pour les trois, parametre par le type d'espace et son identifiant.
 *
 * Navigation « chemin + liste » : la racine de l'espace, puis un dossier ouvert avec ses sous-dossiers et ses
 * fichiers. L'emplacement est le parametre d'URL `folder` (un identifiant, jamais un nom) : « Precedent » et
 * le rechargement gardent la position. Depot, glisser-deposer, suivi de l'analyse (mise a jour automatique),
 * telechargement et espace utilise sont ici ; les boutons d'ecriture sont masques pour une fiche archivee
 * (confort : le serveur controle chaque appel). Tout nom saisi par un utilisateur est affiche en texte, isole
 * dans un <bdi>, jamais en HTML.
 */
@Component({
  selector: 'app-documents-space',
  imports: [
    RouterLink,
    NgTemplateOutlet,
    TranslatePipe,
    DatePipe,
    BytesPipe,
    NoticeBanner,
    OwnerName,
    Pagination,
  ],
  providers: [UploadQueue],
  host: { class: 'embedded' },
  templateUrl: './documents-space.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss', './documents-space.scss'],
})
export class DocumentsSpace {
  private readonly api = inject(FilesApi);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  private readonly bytesPipe = new BytesPipe();
  protected readonly team = inject(TeamDirectory);
  protected readonly uploads = inject(UploadQueue);

  /** Type d'espace : fiche d'un client, d'un voyageur, ou espace interne de l'agence. */
  readonly type = input.required<WorkspaceType>();
  /** Identifiant du client ou du voyageur ; nul pour l'espace interne. */
  readonly workspaceId = input<string | null>(null);
  /** Fiche archivee : lecture et telechargement seulement. */
  readonly archived = input(false);

  protected readonly accept = FILE_INPUT_ACCEPT;
  protected readonly dateFormat = DATE_TIME_FORMAT;
  protected readonly lang = computed(() => this.language.current().code);
  protected readonly statusKey = (status: string): string =>
    enumKey('documents.status', FILE_STATUSES, status);
  protected readonly systemFolderKey = (key: string | null): string =>
    enumKey('documents.systemFolder', SYSTEM_FOLDER_KEYS, key);

  protected readonly state = signal<SpaceState>('loading');
  private readonly folders = signal<readonly FolderResponse[]>([]);
  protected readonly usage = signal<UsageResponse | null>(null);
  protected readonly files = signal<PageResponse<FileResponse> | null>(null);
  protected readonly filesState = signal<FilesState>('idle');
  protected readonly notice = signal<Notice | null>(null);
  /** Annonce aux lecteurs d'ecran (region aria-live) : changements d'etat des fichiers. */
  protected readonly announcement = signal('');
  protected readonly dragging = signal(false);
  protected readonly downloading = signal<ReadonlySet<string>>(new Set());

  private readonly fileInput = viewChild<ElementRef<HTMLInputElement>>('fileInput');
  private readonly query = toSignal(this.route.queryParamMap);
  private openToken = 0;
  private filesToken = 0;
  private page = 0;

  /** Mise a jour automatique des fichiers « En analyse » (3 s, 2 min, onglet cache). */
  private readonly poller = new AnalysisPoller({
    refresh: () => this.reloadSilently(),
    document: this.document,
  });
  protected readonly autoRefreshStopped = computed(
    () => this.poller.timedOut() && this.hasPending(),
  );

  private readonly workspace = computed<Workspace>(() => ({
    type: this.type(),
    id: this.workspaceId(),
  }));

  /** Valeur brute du parametre `folder` : vide ou absente = la racine de l'espace. */
  private readonly folderParam = computed(() => this.query()?.get('folder') || null);
  protected readonly currentFolder = computed<FolderResponse | null>(() => {
    const id = this.folderParam();
    return id === null ? null : (this.folders().find((folder) => folder.id === id) ?? null);
  });
  /** Parametre `folder` qui ne designe aucun dossier visible : lien ancien, droits retires, dossier supprime. */
  private readonly folderMissing = computed(
    () => this.state() === 'ready' && this.folderParam() !== null && this.currentFolder() === null,
  );

  /** Sous-dossiers de l'emplacement courant (la racine de l'espace s'il n'y a pas de dossier ouvert). */
  protected readonly children = computed(() => {
    const parent = this.currentFolder()?.id ?? null;
    return this.folders().filter((folder) => folder.parentId === parent);
  });

  /** Fil de navigation : la racine, puis chaque dossier de l'emplacement courant. */
  protected readonly crumbs = computed<readonly Crumb[]>(() => {
    const path: Crumb[] = [];
    const byId = new Map(this.folders().map((folder) => [folder.id, folder]));
    let folder = this.currentFolder();
    // La profondeur est limitee a 5 par le serveur ; la borne protege d'une liste incoherente (cycle)
    while (folder && path.length < MAX_DEPTH) {
      path.unshift({ folder });
      folder = folder.parentId ? (byId.get(folder.parentId) ?? null) : null;
    }
    return [{ folder: null }, ...path];
  });

  private readonly me = computed(() => this.currentUser.profile()?.id ?? null);
  protected readonly canWrite = computed(() => !this.archived());
  protected readonly canUpload = computed(() => this.canWrite() && this.currentFolder() !== null);

  private readonly limits = computed<UploadLimits>(() => {
    const usage = this.usage();
    return usage
      ? {
          maxFileBytes: usage.maxFileBytes,
          remainingBytes: usage.quotaBytes - usage.usedBytes,
        }
      : { maxFileBytes: null, remainingBytes: null };
  });

  /** Au moins un fichier affiche est « En analyse ». */
  protected readonly hasPending = computed(() =>
    (this.files()?.items ?? []).some((file) => file.status === 'PENDING'),
  );

  /** Part de l'espace utilise, de 0 a 100. */
  protected readonly usagePercent = computed(() => {
    const usage = this.usage();
    if (!usage) {
      return 0;
    }
    if (usage.quotaBytes <= 0) {
      return usage.usedBytes > 0 ? 100 : 0;
    }
    return Math.min(100, Math.round((usage.usedBytes / usage.quotaBytes) * 100));
  });
  /** Au-dela de 90 % : couleur d'alerte. */
  protected readonly usageAlert = computed(() => this.usagePercent() > 90);

  constructor() {
    inject(DestroyRef).onDestroy(() => this.poller.destroy());
    void this.team.load();

    effect(() => {
      const workspace = this.workspace();
      untracked(() => {
        void this.open(workspace);
        void this.loadUsage();
      });
    });

    effect(() => {
      const id = this.currentFolder()?.id ?? null;
      untracked(() => this.folderChanged(id));
    });

    effect(() => {
      if (this.folderMissing()) {
        untracked(() => this.backToRoot());
      }
    });

    this.uploads.completed.pipe(takeUntilDestroyed()).subscribe((file) => {
      void this.loadUsage();
      if (file.folderId === this.currentFolder()?.id) {
        // Un nouveau fichier « En analyse » : la fenetre de 2 minutes repart de zero
        this.poller.reset();
        void this.loadFiles(file.folderId, this.page, true);
      }
    });
  }

  // --- Libelles ------------------------------------------------------------------------------

  protected statusClass(status: string): string {
    switch (status) {
      case 'CLEAN':
        return 'badge-success';
      case 'PENDING':
        return 'badge-info';
      case 'INFECTED':
        return 'badge-danger';
      case 'SCAN_FAILED':
        return 'badge-warning';
      default:
        return 'badge-neutral';
    }
  }

  /** Message d'un envoi en echec, cles et valeurs deja isolees pour une phrase arabe. */
  protected uploadMessage(item: UploadItem): CrmMessage | null {
    return item.error
      ? uploadErrorMessage(item.error, (bytes) => isolate(this.bytesPipe.transform(bytes)))
      : null;
  }

  protected progressPercent(progress: number): number {
    return Math.round(progress * 100);
  }

  // --- Chargement ------------------------------------------------------------------------------

  protected retry(): void {
    void this.open(this.workspace());
  }

  private async open(workspace: Workspace): Promise<void> {
    const token = ++this.openToken;
    this.state.set('loading');
    this.folders.set([]);
    try {
      const folders = await firstValueFrom(this.api.folders(workspace));
      if (token === this.openToken) {
        this.folders.set(folders);
        this.state.set('ready');
      }
    } catch (error) {
      if (token === this.openToken) {
        this.state.set(isNotFound(error) ? 'not-found' : 'error');
      }
    }
  }

  /** L'espace utilise est un confort : s'il ne se charge pas, la jauge est absente et le serveur decidera. */
  private async loadUsage(): Promise<void> {
    try {
      this.usage.set(await firstValueFrom(this.api.usage()));
    } catch {
      // jauge absente, controles de taille et d'espace ignores
    }
  }

  private folderChanged(id: string | null): void {
    this.poller.reset();
    this.page = 0;
    this.announcement.set('');
    this.files.set(null);
    if (id === null) {
      this.filesToken++;
      this.filesState.set('idle');
      this.poller.sync(false);
      return;
    }
    void this.loadFiles(id, 0, false);
  }

  /**
   * Lit une page de fichiers. `silent` (mise a jour automatique, apres un depot) : pas de voyant de
   * chargement, la liste affichee reste en place en cas d'erreur et les changements d'etat sont annonces.
   */
  private async loadFiles(folderId: string, page: number, silent: boolean): Promise<void> {
    const token = ++this.filesToken;
    if (!silent) {
      this.filesState.set('loading');
    }
    try {
      const result = await firstValueFrom(this.api.list(folderId, { page }));
      if (token !== this.filesToken) {
        return;
      }
      if (silent) {
        this.announceChanges(this.files(), result);
      }
      this.page = result.page;
      this.files.set(result);
      this.filesState.set('ready');
      this.poller.sync(this.hasPending());
    } catch (error) {
      if (token !== this.filesToken) {
        return;
      }
      if (isNotFound(error)) {
        this.backToRoot();
        return;
      }
      if (!silent) {
        this.files.set(null);
        this.filesState.set('error');
      }
      // Le minuteur ne se replanifie qu'apres un chargement : sans cet appel, une erreur passagere l'arreterait
      this.poller.sync(this.hasPending());
    }
  }

  private reloadSilently(): Promise<void> {
    const id = this.currentFolder()?.id;
    return id ? this.loadFiles(id, this.page, true) : Promise.resolve();
  }

  protected goTo(page: number): void {
    const id = this.currentFolder()?.id;
    if (id) {
      this.poller.reset();
      void this.loadFiles(id, page, false);
    }
  }

  protected retryFiles(): void {
    const id = this.currentFolder()?.id;
    if (id) {
      this.poller.reset();
      void this.loadFiles(id, this.page, false);
    }
  }

  /** « Actualiser » : relit les fichiers et l'espace utilise, et redonne 2 minutes a la mise a jour automatique. */
  protected refresh(): void {
    const id = this.currentFolder()?.id;
    if (id) {
      this.poller.reset();
      void this.loadFiles(id, this.page, true);
      void this.loadUsage();
    }
  }

  /** Lien ancien, droits retires ou dossier supprime : message « introuvable » et retour a la racine. */
  private backToRoot(): void {
    this.notice.set(messageNotice({ key: 'documents.notFound.folder' }));
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { folder: null },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }

  /** Fichiers dont l'etat a change depuis la lecture precedente : annonces aux lecteurs d'ecran. */
  private announceChanges(
    before: PageResponse<FileResponse> | null,
    after: PageResponse<FileResponse>,
  ): void {
    if (!before) {
      return;
    }
    const previous = new Map(before.items.map((file) => [file.id, file.status]));
    const changes = after.items
      .filter((file) => previous.has(file.id) && previous.get(file.id) !== file.status)
      .map((file) =>
        this.translate.instant('documents.announce', {
          name: isolate(file.name),
          status: this.translate.instant(this.statusKey(file.status)),
        }),
      );
    if (changes.length > 0) {
      this.announcement.set(changes.join(' '));
    }
  }

  // --- Depot ------------------------------------------------------------------------------------

  protected openPicker(): void {
    this.fileInput()?.nativeElement.click();
  }

  protected filesPicked(event: Event): void {
    const input = event.target as HTMLInputElement;
    const picked = Array.from(input.files ?? []);
    // Permet de choisir deux fois le meme fichier de suite
    input.value = '';
    this.addFiles(picked);
  }

  protected dragOver(event: DragEvent): void {
    if (!this.carriesFiles(event)) {
      return;
    }
    // Toujours empecher le comportement par defaut : sinon le navigateur ouvrirait le fichier et quitterait l'application
    event.preventDefault();
    this.dragging.set(this.canUpload());
  }

  protected dragLeave(event: DragEvent): void {
    const zone = event.currentTarget as HTMLElement;
    if (!(event.relatedTarget instanceof Node) || !zone.contains(event.relatedTarget)) {
      this.dragging.set(false);
    }
  }

  protected dropped(event: DragEvent): void {
    if (!this.carriesFiles(event)) {
      return;
    }
    event.preventDefault();
    this.dragging.set(false);
    this.addFiles(Array.from(event.dataTransfer?.files ?? []));
  }

  private carriesFiles(event: DragEvent): boolean {
    return Array.from(event.dataTransfer?.types ?? []).includes('Files');
  }

  private addFiles(files: readonly File[]): void {
    if (files.length === 0) {
      return;
    }
    const folder = this.currentFolder();
    if (this.archived()) {
      this.notice.set(messageNotice({ key: 'documents.archivedHint' }));
    } else if (!folder) {
      this.notice.set(messageNotice({ key: 'documents.rootHint' }));
    } else {
      this.notice.set(null);
      this.uploads.enqueue(files, folder.id, this.limits());
    }
  }

  // --- Telechargement ---------------------------------------------------------------------------

  /**
   * Telecharge un fichier « Pret » : lecture en blob (le jeton est dans un en-tete), puis lien temporaire.
   * Un contenu dont la taille n'est pas celle de la fiche n'est jamais enregistre : le serveur coupe la
   * connexion quand le contenu stocke est altere, et le navigateur signale alors une erreur.
   */
  protected async download(file: FileResponse): Promise<void> {
    if (this.downloading().has(file.id)) {
      return;
    }
    this.downloading.update((set) => new Set(set).add(file.id));
    try {
      const blob = await firstValueFrom(this.api.download(file.id));
      if (blob.size !== file.size) {
        this.notice.set(messageNotice({ key: 'documents.download.incomplete' }));
        return;
      }
      saveBlob(this.document, blob, file.name);
    } catch (error) {
      const message = crmError(await readBlobProblem(error));
      this.notice.set(
        messageNotice(message.detail ? message : { key: 'documents.download.failed' }),
      );
    } finally {
      this.downloading.update((set) => {
        const next = new Set(set);
        next.delete(file.id);
        return next;
      });
    }
  }

  // --- Relance d'analyse ------------------------------------------------------------------------

  /** Relancer l'analyse : l'auteur du fichier ou la permission files.manage (le serveur decide), fiche non archivee. */
  protected canRescan(file: FileResponse): boolean {
    return (
      this.canWrite() &&
      file.status === 'SCAN_FAILED' &&
      (file.createdBy === this.me() || this.currentUser.has(FILES_MANAGE))
    );
  }

  protected async rescan(file: FileResponse): Promise<void> {
    try {
      const updated = await firstValueFrom(this.api.rescan(file.id));
      this.files.update((page) =>
        page
          ? { ...page, items: page.items.map((f) => (f.id === updated.id ? updated : f)) }
          : page,
      );
      this.notice.set(successNotice('documents.rescan.requested'));
      this.poller.reset();
      this.poller.sync(this.hasPending());
    } catch (error) {
      this.notice.set(messageNotice(crmError(error)));
    }
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }

  /** Etat courant d'un fichier envoye : celui de la liste s'il y figure, sinon celui de la reponse du depot. */
  protected liveStatus(item: { readonly file: FileResponse | null }): string | null {
    const sent = item.file;
    if (!sent) {
      return null;
    }
    return this.files()?.items.find((file) => file.id === sent.id)?.status ?? sent.status;
  }
}
