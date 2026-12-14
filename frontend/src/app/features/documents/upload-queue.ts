import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, OnDestroy, computed, inject, signal } from '@angular/core';
import { Subject, Subscription } from 'rxjs';
import { FileResponse, FilesApi } from '../../core/api/files-api';
import { problemCode, problemDetail, problemProperty } from '../../core/http/problem';
import { UploadLimits, UploadRefusal, checkBeforeUpload } from './upload-rules';

/** Nombre d'envois simultanes au plus (plan : un par un, ou deux a la fois). */
export const MAX_PARALLEL_UPLOADS = 2;

/** Raisons de refus du type d'un fichier renvoyees par le serveur (`reason` de file-type-rejected). */
export const TYPE_REJECTIONS = ['NOT_ALLOWED', 'MACROS', 'EXTENSION_MISMATCH'] as const;
export type TypeRejection = (typeof TYPE_REJECTIONS)[number];

/** Pourquoi un envoi a echoue ; l'ecran en tire le message traduit. */
export type UploadError =
  /** Refuse par l'ecran avant l'envoi (extension, taille, espace). */
  | { readonly kind: 'refusal'; readonly refusal: UploadRefusal }
  /** Type refuse par le serveur (415 file-type-rejected), avec sa raison. */
  | { readonly kind: 'rejected'; readonly reason: TypeRejection }
  /** Autre refus du serveur : son message, deja traduit dans la langue de l'interface. */
  | { readonly kind: 'server'; readonly detail: string }
  /** Connexion coupee ou serveur injoignable. */
  | { readonly kind: 'network' }
  | { readonly kind: 'generic' };

export type UploadState = 'queued' | 'uploading' | 'done' | 'failed' | 'cancelled';

/** Une ligne du panneau d'envois. */
export interface UploadItem {
  readonly id: number;
  readonly name: string;
  /** Octets. */
  readonly size: number;
  readonly folderId: string;
  readonly state: UploadState;
  /** De 0 a 1. */
  readonly progress: number;
  readonly error: UploadError | null;
  /** Fiche creee (status PENDING), une fois l'envoi termine. */
  readonly file: FileResponse | null;
}

function isTypeRejection(value: unknown): value is TypeRejection {
  return typeof value === 'string' && (TYPE_REJECTIONS as readonly string[]).includes(value);
}

/** Erreur d'un appel de depot, ramenee a une forme que l'ecran sait traduire. Aucun nom n'y figure. */
export function toUploadError(error: unknown): UploadError {
  if (problemCode(error) === 'file-type-rejected') {
    const reason = problemProperty(error, 'reason');
    if (isTypeRejection(reason)) {
      return { kind: 'rejected', reason };
    }
  }
  const detail = problemDetail(error);
  if (detail) {
    return { kind: 'server', detail };
  }
  if (error instanceof HttpErrorResponse && error.status === 0) {
    return { kind: 'network' };
  }
  return { kind: 'generic' };
}

/**
 * File d'envois d'un espace : controles avant envoi, deux envois au plus a la fois, progression,
 * annulation. Un service par ecran Documents (fourni par le composant) : quitter l'ecran abandonne
 * les envois en cours (XHR.abort). Le serveur reste la reference : chaque erreur qu'il renvoie est
 * traduite, jamais devinee.
 */
@Injectable()
export class UploadQueue implements OnDestroy {
  private readonly api = inject(FilesApi);

  private readonly itemList = signal<readonly UploadItem[]>([]);
  readonly items = this.itemList.asReadonly();
  /** Au moins un envoi en attente ou en cours. */
  readonly active = computed(() =>
    this.itemList().some((item) => item.state === 'queued' || item.state === 'uploading'),
  );
  /** Chaque fichier cree : l'ecran relit son dossier et l'espace utilise. */
  readonly completed = new Subject<FileResponse>();

  private readonly files = new Map<number, File>();
  private readonly running = new Map<number, Subscription>();
  private nextId = 1;

  /**
   * Ajoute des fichiers. Chacun est controle (extension, taille, espace restant en comptant les envois deja
   * acceptes) : un fichier refuse devient une ligne en erreur, sans requete ; les autres attendent leur tour.
   */
  enqueue(files: readonly File[], folderId: string, limits: UploadLimits): void {
    let remaining =
      limits.remainingBytes === null ? null : limits.remainingBytes - this.reservedBytes();
    const added: UploadItem[] = [];
    for (const file of files) {
      const id = this.nextId++;
      const base = { id, name: file.name, size: file.size, folderId, progress: 0, file: null };
      const refusal = checkBeforeUpload(file, {
        maxFileBytes: limits.maxFileBytes,
        remainingBytes: remaining,
      });
      if (refusal) {
        added.push({ ...base, state: 'failed', error: { kind: 'refusal', refusal } });
        continue;
      }
      if (remaining !== null) {
        remaining -= file.size;
      }
      this.files.set(id, file);
      added.push({ ...base, state: 'queued', error: null });
    }
    this.itemList.update((items) => [...items, ...added]);
    this.pump();
  }

  /** Annule un envoi en attente ou en cours (l'envoi en cours est abandonne). */
  cancel(id: number): void {
    const item = this.find(id);
    if (!item || (item.state !== 'queued' && item.state !== 'uploading')) {
      return;
    }
    this.running.get(id)?.unsubscribe();
    this.running.delete(id);
    this.files.delete(id);
    this.patch(id, { state: 'cancelled' });
    this.pump();
  }

  /**
   * Annule tous les envois en attente ou en cours (l'utilisateur a confirme qu'il quitte l'ecran) : chaque
   * requete en cours est interrompue, aucune ligne ne reste « en cours ».
   */
  cancelAll(): void {
    // Les envois en attente d'abord : annuler un envoi en cours ferait demarrer le suivant, qui serait
    // aussitot interrompu apres avoir envoye une partie du fichier
    for (const item of this.itemList()) {
      if (item.state === 'queued') {
        this.files.delete(item.id);
      }
    }
    this.itemList.update((items) =>
      items.map((item): UploadItem =>
        item.state === 'queued' ? { ...item, state: 'cancelled' } : item,
      ),
    );
    for (const id of [...this.running.keys()]) {
      this.cancel(id);
    }
  }

  /** Retire une ligne terminee du panneau. */
  dismiss(id: number): void {
    const item = this.find(id);
    if (!item || item.state === 'queued' || item.state === 'uploading') {
      return;
    }
    this.itemList.update((items) => items.filter((other) => other.id !== id));
  }

  ngOnDestroy(): void {
    for (const subscription of this.running.values()) {
      subscription.unsubscribe();
    }
    this.running.clear();
    this.files.clear();
    this.completed.complete();
  }

  private reservedBytes(): number {
    return this.itemList()
      .filter((item) => item.state === 'queued' || item.state === 'uploading')
      .reduce((sum, item) => sum + item.size, 0);
  }

  private pump(): void {
    while (this.running.size < MAX_PARALLEL_UPLOADS) {
      const next = this.itemList().find((item) => item.state === 'queued');
      if (!next) {
        return;
      }
      this.start(next);
    }
  }

  private start(item: UploadItem): void {
    const file = this.files.get(item.id);
    if (!file) {
      this.patch(item.id, { state: 'failed', error: { kind: 'generic' } });
      return;
    }
    this.patch(item.id, { state: 'uploading' });
    // Enregistre avant de s'abonner : un flux synchrone (tests) se termine avant le retour de subscribe()
    const subscription = new Subscription();
    this.running.set(item.id, subscription);
    subscription.add(
      this.api.upload(item.folderId, file).subscribe({
        next: (event) => {
          if (event.kind === 'progress') {
            const total = event.total ?? item.size;
            this.patch(item.id, { progress: total > 0 ? Math.min(1, event.loaded / total) : 0 });
            return;
          }
          this.finish(item.id, { state: 'done', progress: 1, file: event.file });
          this.completed.next(event.file);
        },
        error: (error: unknown) =>
          this.finish(item.id, { state: 'failed', error: toUploadError(error) }),
        complete: () => {
          // Flux termine sans reponse : ne jamais laisser une ligne « en cours » indefiniment
          if (this.find(item.id)?.state === 'uploading') {
            this.finish(item.id, { state: 'failed', error: { kind: 'generic' } });
          }
        },
      }),
    );
  }

  private finish(id: number, change: Partial<UploadItem>): void {
    const subscription = this.running.get(id);
    this.running.delete(id);
    subscription?.unsubscribe();
    this.files.delete(id);
    this.patch(id, change);
    this.pump();
  }

  private find(id: number): UploadItem | undefined {
    return this.itemList().find((item) => item.id === id);
  }

  private patch(id: number, change: Partial<UploadItem>): void {
    this.itemList.update((items) =>
      items.map((item) => (item.id === id ? { ...item, ...change } : item)),
    );
  }
}
