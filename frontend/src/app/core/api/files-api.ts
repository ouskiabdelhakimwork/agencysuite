import { HttpClient, HttpEventType, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, filter, map } from 'rxjs';
import { PageResponse } from './crm';

/**
 * API des fichiers (module `files` du backend, `/api/v1/files/...`) : espaces et dossiers,
 * liste, depot en corps brut, telechargement, relance d'analyse, espace utilise. Types ecrits a
 * la main d'apres les DTO Java (FileResponses) ; le serveur reste la reference pour chaque regle.
 */

/** Espaces de fichiers : fiche d'un client, fiche d'un voyageur, ou espace interne de l'agence. */
export const WORKSPACE_TYPES = ['customer', 'traveler', 'internal'] as const;
export type WorkspaceType = (typeof WORKSPACE_TYPES)[number];

/** Un espace : `id` est celui du client ou du voyageur, nul pour l'espace interne. */
export interface Workspace {
  readonly type: WorkspaceType;
  readonly id: string | null;
}

/** Cles des dossiers types (StandardFolders) : le nom d'un dossier type est sa cle, traduite par l'ecran. */
export const SYSTEM_FOLDER_KEYS = [
  'IDENTITY',
  'CONTRACTS',
  'INVOICES',
  'MISC',
  'VISAS',
  'AGENCY',
  'TEMPLATES',
] as const;

/** Dossier d'un espace (record FolderResponse). `systemKey` non nul : dossier type. */
export interface FolderResponse {
  readonly id: string;
  readonly parentId: string | null;
  readonly name: string;
  readonly systemKey: string | null;
  readonly sensitive: boolean;
  readonly version: number;
}

/** Etats d'un fichier, alignes sur l'enum backend FileStatus. Seul CLEAN est telechargeable. */
export const FILE_STATUSES = ['UPLOADING', 'PENDING', 'CLEAN', 'INFECTED', 'SCAN_FAILED'] as const;
export type FileStatus = (typeof FILE_STATUSES)[number];

export function isFileStatus(value: unknown): value is FileStatus {
  return typeof value === 'string' && (FILE_STATUSES as readonly string[]).includes(value);
}

/** Fiche d'un fichier (record FileResponse). La signature de menace n'est jamais affichee. */
export interface FileResponse {
  readonly id: string;
  readonly folderId: string;
  readonly name: string;
  readonly contentType: string;
  /** Octets. */
  readonly size: number;
  readonly status: FileStatus;
  readonly scanSignature: string | null;
  /** Instant ISO-8601. */
  readonly scannedAt: string | null;
  readonly sensitive: boolean;
  readonly sha256: string | null;
  /** Instant ISO-8601. */
  readonly createdAt: string;
  readonly createdBy: string;
  readonly version: number;
  readonly deletedAt: string | null;
  readonly deletedBy: string | null;
}

/**
 * Fichier remis dans son dossier (record RestoredFileResponse) : `folder` est le dossier ou il est revenu
 * (son dossier d'origine, ou Divers / Identite si celui-ci a ete supprime) et `renamed` est vrai si son
 * nom a recu un suffixe « (2) » parce que le dossier avait deja un fichier de ce nom.
 */
export interface RestoredFileResponse {
  readonly file: FileResponse;
  readonly folder: FolderResponse;
  readonly renamed: boolean;
}

/** Espace utilise et quota, en octets (record UsageResponse). `usedBytes` compte la corbeille. */
export interface UsageResponse {
  readonly usedBytes: number;
  readonly quotaBytes: number;
  readonly maxFileBytes: number;
}

/** Tris de la liste d'un dossier (parametre `sort`). */
export type FileSort = 'name' | '-createdAt';

export interface FileListQuery {
  readonly page?: number;
  readonly size?: number;
  readonly sort?: FileSort;
}

/** Pagination de la corbeille (le serveur la trie : les plus recents d'abord). */
export interface TrashQuery {
  readonly page?: number;
  readonly size?: number;
}

/** Evenement d'un envoi : progression (octets), puis la fiche du fichier cree (status PENDING). */
export type UploadEvent =
  | { readonly kind: 'progress'; readonly loaded: number; readonly total: number | null }
  | { readonly kind: 'done'; readonly file: FileResponse };

export const FILES_PAGE_SIZE = 25;

const BASE = '/api/v1/files';

/**
 * Valeur de l'en-tete `X-File-Name` : RFC 5987, `UTF-8''` puis le nom encode en pourcentage. Plus
 * strict que encodeURIComponent, qui laisse passer `'`, `(`, `)` et `*` (hors du jeu `attr-char` de la
 * RFC) : le serveur n'accepte que de l'ASCII, un nom arabe ou accentue ne passe jamais brut.
 */
export function fileNameHeader(name: string): string {
  const encoded = encodeURIComponent(name).replace(
    /['()*]/g,
    (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase(),
  );
  return `UTF-8''${encoded}`;
}

/** Racine des appels d'un espace : `/workspaces/internal` ou `/workspaces/<type>/<id>`. */
function workspaceUrl(workspace: Workspace): string {
  const path =
    workspace.type === 'internal'
      ? 'internal'
      : `${workspace.type}/${encodeURIComponent(workspace.id ?? '')}`;
  return `${BASE}/workspaces/${path}`;
}

@Injectable({ providedIn: 'root' })
export class FilesApi {
  private readonly http = inject(HttpClient);

  /**
   * Dossiers de l'espace, a plat (avec `parentId`), types d'abord. Ouvrir l'espace cree son
   * arborescence type la premiere fois. Sans identity.read, les dossiers sensibles n'y figurent pas.
   */
  folders(workspace: Workspace): Observable<FolderResponse[]> {
    return this.http.get<FolderResponse[]>(`${workspaceUrl(workspace)}/folders`);
  }

  // --- Dossiers : creer, renommer, deplacer, supprimer ----------------------------------------------

  /** Cree un dossier a la racine de l'espace. */
  createFolder(workspace: Workspace, name: string): Observable<FolderResponse> {
    return this.http.post<FolderResponse>(`${workspaceUrl(workspace)}/folders`, { name });
  }

  /** Cree un sous-dossier (profondeur maximale 5, verifiee par le serveur). */
  createSubfolder(parentId: string, name: string): Observable<FolderResponse> {
    return this.http.post<FolderResponse>(
      `${BASE}/folders/${encodeURIComponent(parentId)}/folders`,
      {
        name,
      },
    );
  }

  /** Renomme un dossier (jamais un dossier type : 409 system-folder-locked). */
  renameFolder(id: string, name: string): Observable<FolderResponse> {
    return this.http.patch<FolderResponse>(`${BASE}/folders/${encodeURIComponent(id)}`, { name });
  }

  /** Deplace un dossier dans le meme espace ; `parentId` nul : a la racine de l'espace. */
  moveFolder(id: string, parentId: string | null): Observable<FolderResponse> {
    return this.http.post<FolderResponse>(`${BASE}/folders/${encodeURIComponent(id)}/move`, {
      parentId,
    });
  }

  /** Supprime un dossier vide (409 folder-not-empty sinon). */
  deleteFolder(id: string): Observable<void> {
    return this.http.delete<void>(`${BASE}/folders/${encodeURIComponent(id)}`);
  }

  /** Fichiers d'un dossier hors corbeille ; les envois en cours ne sont pas listes. */
  list(folderId: string, query: FileListQuery = {}): Observable<PageResponse<FileResponse>> {
    const params = new HttpParams()
      .set('page', query.page ?? 0)
      .set('size', query.size ?? FILES_PAGE_SIZE)
      .set('sort', query.sort ?? 'name');
    return this.http.get<PageResponse<FileResponse>>(
      `${BASE}/folders/${encodeURIComponent(folderId)}/files`,
      { params },
    );
  }

  get(id: string): Observable<FileResponse> {
    return this.http.get<FileResponse>(`${BASE}/files/${encodeURIComponent(id)}`);
  }

  usage(): Observable<UsageResponse> {
    return this.http.get<UsageResponse>(`${BASE}/usage`);
  }

  /**
   * Depot d'un fichier : le corps de la requete est le fichier lui-meme (`application/octet-stream`,
   * jamais de FormData ni de multipart), le nom est dans `X-File-Name` (RFC 5987). La taille part dans
   * Content-Length, ajoute par le navigateur. Emet la progression, puis la fiche creee ; se desabonner
   * abandonne l'envoi (XHR.abort). La progression suppose le backend XHR (voir app.config.ts).
   */
  upload(folderId: string, file: File): Observable<UploadEvent> {
    return this.http
      .post<FileResponse>(`${BASE}/folders/${encodeURIComponent(folderId)}/files`, file, {
        headers: new HttpHeaders({
          'Content-Type': 'application/octet-stream',
          'X-File-Name': fileNameHeader(file.name),
        }),
        observe: 'events',
        reportProgress: true,
      })
      .pipe(
        map((event): UploadEvent | null => {
          if (event.type === HttpEventType.UploadProgress) {
            return { kind: 'progress', loaded: event.loaded, total: event.total ?? null };
          }
          if (event.type === HttpEventType.Response && event.body) {
            return { kind: 'done', file: event.body };
          }
          return null;
        }),
        filter((event): event is UploadEvent => event !== null),
      );
  }

  /**
   * Contenu d'un fichier CLEAN. Le jeton est dans un en-tete : un lien simple ne peut pas le porter,
   * le contenu est donc lu en blob puis enregistre par l'ecran.
   */
  download(id: string): Observable<Blob> {
    return this.http.get(`${BASE}/files/${encodeURIComponent(id)}/content`, {
      responseType: 'blob',
    });
  }

  /** Relance l'analyse d'un fichier SCAN_FAILED (auteur ou files.manage) : il repasse en PENDING. */
  rescan(id: string): Observable<FileResponse> {
    return this.http.post<FileResponse>(`${BASE}/files/${encodeURIComponent(id)}/rescan`, null);
  }

  // --- Fichiers : renommer, deplacer, corbeille -------------------------------------------------------

  /** Renomme un fichier ; l'extension doit rester coherente avec le contenu (415 sinon). */
  renameFile(id: string, name: string): Observable<FileResponse> {
    return this.http.patch<FileResponse>(`${BASE}/files/${encodeURIComponent(id)}`, { name });
  }

  /** Deplace un fichier dans un autre dossier du meme espace. */
  moveFile(id: string, folderId: string): Observable<FileResponse> {
    return this.http.post<FileResponse>(`${BASE}/files/${encodeURIComponent(id)}/move`, {
      folderId,
    });
  }

  /** Met un fichier a la corbeille (auteur ou files.manage). */
  deleteFile(id: string): Observable<void> {
    return this.http.delete<void>(`${BASE}/files/${encodeURIComponent(id)}`);
  }

  /** Sort un fichier de la corbeille (auteur ou files.manage) : la reponse dit ou il est revenu. */
  restoreFile(id: string): Observable<RestoredFileResponse> {
    return this.http.post<RestoredFileResponse>(
      `${BASE}/files/${encodeURIComponent(id)}/restore`,
      null,
    );
  }

  /** Corbeille de l'espace : fichiers supprimes (`deletedAt`, `deletedBy`), les plus recents d'abord. */
  trash(workspace: Workspace, query: TrashQuery = {}): Observable<PageResponse<FileResponse>> {
    const params = new HttpParams()
      .set('page', query.page ?? 0)
      .set('size', query.size ?? FILES_PAGE_SIZE);
    return this.http.get<PageResponse<FileResponse>>(`${workspaceUrl(workspace)}/trash`, {
      params,
    });
  }
}
