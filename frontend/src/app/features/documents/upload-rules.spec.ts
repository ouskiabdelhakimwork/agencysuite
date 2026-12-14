import {
  ACCEPTED_EXTENSIONS,
  ACCEPTED_FILE_TYPES,
  FILE_INPUT_ACCEPT,
  checkBeforeUpload,
  fileExtension,
} from './upload-rules';

const NO_LIMIT = { maxFileBytes: null, remainingBytes: null };
const MIB = 1024 * 1024;

describe('accepted file types (copy of FileTypePolicy)', () => {
  it('accepts exactly the extensions of the server list', () => {
    expect([...ACCEPTED_EXTENSIONS].sort()).toEqual(
      ['csv', 'docx', 'heic', 'heif', 'jpeg', 'jpg', 'pdf', 'png', 'txt', 'xlsx'].sort(),
    );
  });

  it('declares the nine detected types of the server list', () => {
    expect(ACCEPTED_FILE_TYPES.map((t) => t.mime)).toEqual([
      'application/pdf',
      'image/jpeg',
      'image/png',
      'image/heic',
      'image/heif',
      'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
      'text/plain',
      'text/csv',
    ]);
  });

  it('builds the accept attribute of the picker from that single list, image types included', () => {
    const accept = FILE_INPUT_ACCEPT.split(',');
    expect(accept).toContain('image/jpeg');
    expect(accept).toContain('.pdf');
    expect(accept).toContain('.heic');
    expect(accept).not.toContain('.svg');
    expect(new Set(accept).size).toBe(accept.length);
  });
});

describe('fileExtension', () => {
  it.each([
    ['rapport.pdf', 'pdf'],
    ['PHOTO.JPG', 'jpg'],
    ['archive.tar.gz', 'gz'],
    ['sans-extension', ''],
    ['point-final.', ''],
    ['.gitignore', 'gitignore'],
    ['جواز السفر.PDF', 'pdf'],
  ])('reads the extension of %s', (name, expected) => {
    expect(fileExtension(name)).toBe(expected);
  });
});

describe('checkBeforeUpload', () => {
  it.each(['a.pdf', 'a.JPG', 'a.jpeg', 'a.png', 'a.heic', 'a.docx', 'a.xlsx', 'a.txt', 'a.csv'])(
    'lets %s through',
    (name) => {
      expect(checkBeforeUpload({ name, size: 10 }, NO_LIMIT)).toBeNull();
    },
  );

  it.each([
    'logo.svg',
    'page.html',
    'setup.exe',
    'macro.docm',
    'macro.xlsm',
    'old.doc',
    'a.zip',
    'sans',
  ])('refuses %s on its extension', (name) => {
    expect(checkBeforeUpload({ name, size: 10 }, NO_LIMIT)).toEqual({ code: 'extension' });
  });

  it('refuses a file larger than the maximum size, and accepts one of exactly that size', () => {
    const limits = { maxFileBytes: 25 * MIB, remainingBytes: null };
    expect(checkBeforeUpload({ name: 'a.pdf', size: 25 * MIB }, limits)).toBeNull();
    expect(checkBeforeUpload({ name: 'a.pdf', size: 25 * MIB + 1 }, limits)).toEqual({
      code: 'tooLarge',
      maxBytes: 25 * MIB,
    });
  });

  it('refuses a file that does not fit in the remaining space', () => {
    const limits = { maxFileBytes: 25 * MIB, remainingBytes: 3 * MIB };
    expect(checkBeforeUpload({ name: 'a.pdf', size: 3 * MIB }, limits)).toBeNull();
    expect(checkBeforeUpload({ name: 'a.pdf', size: 3 * MIB + 1 }, limits)).toEqual({
      code: 'quota',
      remainingBytes: 3 * MIB,
    });
  });

  it('reports no remaining space (not a negative one) when the quota is exceeded already', () => {
    expect(
      checkBeforeUpload({ name: 'a.pdf', size: 1 }, { maxFileBytes: null, remainingBytes: -5 }),
    ).toEqual({ code: 'quota', remainingBytes: 0 });
  });

  it('judges the extension first, then the size, then the space', () => {
    const tight = { maxFileBytes: 1, remainingBytes: 1 };
    expect(checkBeforeUpload({ name: 'a.svg', size: 100 }, tight)).toEqual({ code: 'extension' });
    expect(checkBeforeUpload({ name: 'a.pdf', size: 100 }, tight)).toEqual({
      code: 'tooLarge',
      maxBytes: 1,
    });
  });

  it('skips a check whose limit is unknown: the server will decide', () => {
    expect(checkBeforeUpload({ name: 'a.pdf', size: 10 ** 12 }, NO_LIMIT)).toBeNull();
  });
});
