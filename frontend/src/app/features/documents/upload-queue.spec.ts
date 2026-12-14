import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Observable, Subject } from 'rxjs';
import { FileResponse, FilesApi, UploadEvent } from '../../core/api/files-api';
import { MAX_PARALLEL_UPLOADS, UploadItem, UploadQueue, toUploadError } from './upload-queue';

const FOLDER = '0190a1b2-0000-7000-8000-0000000000f1';
const MIB = 1024 * 1024;
const NO_LIMIT = { maxFileBytes: null, remainingBytes: null };

function created(name: string, size: number): FileResponse {
  return {
    id:
      '0190a1b2-0000-7000-8000-' +
      String(Math.abs(hash(name)))
        .padStart(12, '0')
        .slice(0, 12),
    folderId: FOLDER,
    name,
    contentType: 'application/pdf',
    size,
    status: 'PENDING',
    scanSignature: null,
    scannedAt: null,
    sensitive: false,
    sha256: null,
    createdAt: '2026-12-13T10:00:00Z',
    createdBy: '0190a1b2-0000-7000-8000-000000000001',
    version: 0,
    deletedAt: null,
    deletedBy: null,
  };
}

function hash(text: string): number {
  return [...text].reduce((h, c) => (h * 31 + c.charCodeAt(0)) | 0, 7);
}

function problem(status: number, code: string, extra: Record<string, unknown> = {}) {
  return new HttpErrorResponse({
    status,
    error: { type: `urn:agencysuite:problem:${code}`, title: 'x', status, ...extra },
  });
}

function pdf(name: string, size = 10): File {
  return new File(['x'.repeat(size)], name);
}

describe('UploadQueue', () => {
  /** Un flux par envoi : le test decide quand il progresse, aboutit ou echoue. */
  let streams: {
    folderId: string;
    file: File;
    subject: Subject<UploadEvent>;
    unsubscribed: boolean;
  }[];
  let queue: UploadQueue;

  beforeEach(() => {
    streams = [];
    const api = {
      // Le flux ne demarre qu'a l'abonnement ; sa fin (annulation comprise) leve `unsubscribed`
      upload: vi.fn(
        (folderId: string, file: File) =>
          new Observable<UploadEvent>((subscriber) => {
            const stream = {
              folderId,
              file,
              subject: new Subject<UploadEvent>(),
              unsubscribed: false,
            };
            streams.push(stream);
            const inner = stream.subject.subscribe(subscriber);
            return () => {
              stream.unsubscribed = true;
              inner.unsubscribe();
            };
          }),
      ),
    };
    TestBed.configureTestingModule({
      providers: [UploadQueue, { provide: FilesApi, useValue: api }],
    });
    queue = TestBed.inject(UploadQueue);
  });

  const items = (): readonly UploadItem[] => queue.items();
  const states = () => items().map((item) => item.state);

  it('sends one file: queued, then uploading, then done with the created file', () => {
    const done: FileResponse[] = [];
    queue.completed.subscribe((file) => done.push(file));

    queue.enqueue([pdf('passeport.pdf', 100)], FOLDER, NO_LIMIT);

    expect(states()).toEqual(['uploading']);
    expect(streams).toHaveLength(1);
    expect(streams[0].folderId).toBe(FOLDER);
    expect(queue.active()).toBe(true);

    streams[0].subject.next({ kind: 'progress', loaded: 25, total: 100 });
    expect(items()[0].progress).toBe(0.25);

    const file = created('passeport.pdf', 100);
    streams[0].subject.next({ kind: 'done', file });
    streams[0].subject.complete();

    expect(states()).toEqual(['done']);
    expect(items()[0].progress).toBe(1);
    expect(items()[0].file).toEqual(file);
    expect(done).toEqual([file]);
    expect(queue.active()).toBe(false);
  });

  it('sends two files at a time at most and starts the next one when a slot is free', () => {
    expect(MAX_PARALLEL_UPLOADS).toBe(2);

    queue.enqueue([pdf('a.pdf'), pdf('b.pdf'), pdf('c.pdf')], FOLDER, NO_LIMIT);

    expect(states()).toEqual(['uploading', 'uploading', 'queued']);
    expect(streams).toHaveLength(2);

    streams[0].subject.next({ kind: 'done', file: created('a.pdf', 10) });

    expect(states()).toEqual(['done', 'uploading', 'uploading']);
    expect(streams).toHaveLength(3);
    expect(streams[2].file.name).toBe('c.pdf');
  });

  it('computes the progress against the size of the file when the total is unknown', () => {
    queue.enqueue([pdf('a.pdf', 200)], FOLDER, NO_LIMIT);

    streams[0].subject.next({ kind: 'progress', loaded: 50, total: null });

    expect(items()[0].progress).toBe(0.25);
  });

  describe('checks before sending', () => {
    it('refuses a forbidden extension at once, with no request', () => {
      queue.enqueue([pdf('logo.svg')], FOLDER, NO_LIMIT);

      expect(streams).toHaveLength(0);
      expect(items()[0]).toMatchObject({
        state: 'failed',
        error: { kind: 'refusal', refusal: { code: 'extension' } },
      });
    });

    it('refuses a file over the maximum size, with no request', () => {
      queue.enqueue([pdf('gros.pdf', 30)], FOLDER, { maxFileBytes: 25, remainingBytes: null });

      expect(streams).toHaveLength(0);
      expect(items()[0].error).toEqual({
        kind: 'refusal',
        refusal: { code: 'tooLarge', maxBytes: 25 },
      });
    });

    it('refuses a file that does not fit in the remaining space', () => {
      queue.enqueue([pdf('a.pdf', 60)], FOLDER, { maxFileBytes: null, remainingBytes: 50 });

      expect(streams).toHaveLength(0);
      expect(items()[0].error).toEqual({
        kind: 'refusal',
        refusal: { code: 'quota', remainingBytes: 50 },
      });
    });

    it('counts the files already accepted in the same batch against the remaining space', () => {
      queue.enqueue([pdf('a.pdf', 30), pdf('b.pdf', 30), pdf('c.pdf', 15)], FOLDER, {
        maxFileBytes: null,
        remainingBytes: 50,
      });

      expect(states()).toEqual(['uploading', 'failed', 'uploading']);
      expect(items()[1].error).toEqual({
        kind: 'refusal',
        refusal: { code: 'quota', remainingBytes: 20 },
      });
    });

    it('counts the files of earlier batches that are still queued or uploading', () => {
      const limits = { maxFileBytes: null, remainingBytes: 50 };
      queue.enqueue([pdf('a.pdf', 40)], FOLDER, limits);
      queue.enqueue([pdf('b.pdf', 40)], FOLDER, limits);

      expect(states()).toEqual(['uploading', 'failed']);
    });

    it('keeps sending the files that pass when others are refused', () => {
      queue.enqueue([pdf('a.svg'), pdf('b.pdf')], FOLDER, NO_LIMIT);

      expect(states()).toEqual(['failed', 'uploading']);
      expect(streams).toHaveLength(1);
      expect(streams[0].file.name).toBe('b.pdf');
    });
  });

  describe('cancel', () => {
    it('abandons the upload in progress and starts the next one', () => {
      queue.enqueue([pdf('a.pdf'), pdf('b.pdf'), pdf('c.pdf')], FOLDER, NO_LIMIT);

      queue.cancel(items()[0].id);

      expect(streams[0].unsubscribed).toBe(true);
      expect(states()).toEqual(['cancelled', 'uploading', 'uploading']);
    });

    it('removes a queued file from the queue without ever sending it', () => {
      queue.enqueue([pdf('a.pdf'), pdf('b.pdf'), pdf('c.pdf')], FOLDER, NO_LIMIT);

      queue.cancel(items()[2].id);
      streams[0].subject.next({ kind: 'done', file: created('a.pdf', 10) });
      streams[1].subject.next({ kind: 'done', file: created('b.pdf', 10) });

      expect(states()).toEqual(['done', 'done', 'cancelled']);
      expect(streams).toHaveLength(2);
    });

    it('does nothing for a finished or unknown upload', () => {
      queue.enqueue([pdf('a.pdf')], FOLDER, NO_LIMIT);
      streams[0].subject.next({ kind: 'done', file: created('a.pdf', 10) });

      queue.cancel(items()[0].id);
      queue.cancel(999);

      expect(states()).toEqual(['done']);
    });

    it('abandons every upload in progress when the screen is left', () => {
      queue.enqueue([pdf('a.pdf'), pdf('b.pdf')], FOLDER, NO_LIMIT);

      queue.ngOnDestroy();

      expect(streams.map((s) => s.unsubscribed)).toEqual([true, true]);
    });

    describe('cancelAll (the user confirmed that they leave)', () => {
      it('interrupts the uploads in progress and drops the ones still waiting, none of them being sent', () => {
        queue.enqueue([pdf('a.pdf'), pdf('b.pdf'), pdf('c.pdf'), pdf('d.pdf')], FOLDER, NO_LIMIT);
        expect(states()).toEqual(['uploading', 'uploading', 'queued', 'queued']);

        queue.cancelAll();

        expect(streams.map((s) => s.unsubscribed)).toEqual([true, true]);
        expect(states()).toEqual(['cancelled', 'cancelled', 'cancelled', 'cancelled']);
        // Annuler un envoi en cours ne doit pas faire partir le suivant
        expect(streams).toHaveLength(2);
        expect(queue.active()).toBe(false);
      });

      it('leaves the finished and the failed lines as they are', () => {
        queue.enqueue([pdf('a.pdf'), pdf('b.pdf'), pdf('c.svg')], FOLDER, NO_LIMIT);
        streams[0].subject.next({ kind: 'done', file: created('a.pdf', 10) });

        queue.cancelAll();

        expect(states()).toEqual(['done', 'cancelled', 'failed']);
      });

      it('does nothing when nothing is in progress', () => {
        queue.cancelAll();

        expect(items()).toEqual([]);
        expect(queue.active()).toBe(false);
      });
    });
  });

  describe('errors of the server', () => {
    it('keeps the reason of a refused type', () => {
      queue.enqueue([pdf('a.pdf')], FOLDER, NO_LIMIT);

      streams[0].subject.error(problem(415, 'file-type-rejected', { reason: 'MACROS' }));

      expect(items()[0]).toMatchObject({
        state: 'failed',
        error: { kind: 'rejected', reason: 'MACROS' },
      });
    });

    it('frees the slot of a failed upload for the next file', () => {
      queue.enqueue([pdf('a.pdf'), pdf('b.pdf'), pdf('c.pdf')], FOLDER, NO_LIMIT);

      streams[0].subject.error(problem(413, 'file-too-large'));

      expect(states()).toEqual(['failed', 'uploading', 'uploading']);
    });

    it('marks an upload whose stream ends without answer as failed', () => {
      queue.enqueue([pdf('a.pdf')], FOLDER, NO_LIMIT);

      streams[0].subject.complete();

      expect(items()[0]).toMatchObject({ state: 'failed', error: { kind: 'generic' } });
    });
  });

  describe('toUploadError', () => {
    it.each(['NOT_ALLOWED', 'MACROS', 'EXTENSION_MISMATCH'])('reads the reason %s', (reason) => {
      expect(toUploadError(problem(415, 'file-type-rejected', { reason }))).toEqual({
        kind: 'rejected',
        reason,
      });
    });

    it('falls back to the translated message of the server for an unknown reason', () => {
      const error = problem(415, 'file-type-rejected', {
        reason: 'SOMETHING_NEW',
        detail: 'Refusé.',
      });
      expect(toUploadError(error)).toEqual({ kind: 'server', detail: 'Refusé.' });
    });

    it.each([
      [413, 'storage-quota-exceeded'],
      [400, 'invalid-file-name'],
      [409, 'workspace-archived'],
    ])('keeps the translated message of a %d %s', (status, code) => {
      expect(toUploadError(problem(status, code, { detail: 'Message traduit.' }))).toEqual({
        kind: 'server',
        detail: 'Message traduit.',
      });
    });

    it('recognises a broken connection', () => {
      expect(
        toUploadError(new HttpErrorResponse({ status: 0, error: new ProgressEvent('error') })),
      ).toEqual({
        kind: 'network',
      });
    });

    it('never forwards a technical message that is not a problem of the backend', () => {
      const error = new HttpErrorResponse({
        status: 500,
        error: 'java.lang.NullPointerException at ...',
      });
      expect(toUploadError(error)).toEqual({ kind: 'generic' });
    });
  });

  describe('panel', () => {
    it('removes a finished line, never one that is still running', () => {
      queue.enqueue([pdf('a.svg'), pdf('b.pdf')], FOLDER, NO_LIMIT);

      queue.dismiss(items()[0].id);
      queue.dismiss(items()[0].id);

      expect(items().map((i) => i.name)).toEqual(['b.pdf']);
      expect(states()).toEqual(['uploading']);
    });
  });

  it('stays under the limits of a 25 MiB server file', () => {
    queue.enqueue([pdf('ok.pdf', 25 * 1024)], FOLDER, {
      maxFileBytes: 25 * MIB,
      remainingBytes: 100 * MIB,
    });

    expect(states()).toEqual(['uploading']);
  });
});
