import { CONTRAST_PAIRS } from './contrast-pairs';
import { WCAG_AA_TEXT, contrastRatio } from './contrast';

/**
 * Contrôles de l'habillage (plan « Habillage de l'interface », sections 3.1 et 9) :
 * - chaque paire texte / fond de CONTRAST_PAIRS atteint son seuil WCAG AA, avec les valeurs
 *   réelles de styles/_tokens.scss ;
 * - aucune couleur écrite en valeur hors du fichier des jetons ;
 * - aucune propriété physique left/right (RTL).
 *
 * Ces tests lisent les sources : `node:fs` est chargé dynamiquement (pas de @types/node dans le
 * projet) et les chemins partent du dossier du projet (frontend/), où Vitest est lancé.
 */

interface DirEntry {
  readonly name: string;
  isDirectory(): boolean;
}

interface NodeFs {
  readFileSync(path: string, encoding: 'utf8'): string;
  readdirSync(path: string, options: { withFileTypes: true }): DirEntry[];
}

let fs: NodeFs;
let root: string;

function read(relativePath: string): string {
  return fs.readFileSync(`${root}/${relativePath}`, 'utf8');
}

/** Fichiers sous un dossier (chemins relatifs au projet), triés. */
function filesUnder(directory: string, extensions: readonly string[]): string[] {
  const found: string[] = [];
  for (const entry of fs.readdirSync(`${root}/${directory}`, { withFileTypes: true })) {
    const path = `${directory}/${entry.name}`;
    if (entry.isDirectory()) {
      found.push(...filesUnder(path, extensions));
    } else if (extensions.some((e) => entry.name.endsWith(e))) {
      found.push(path);
    }
  }
  return found.sort();
}

/** Jetons `--nom: valeur;` de _tokens.scss, `var(--autre)` résolu ; seules les valeurs hexadécimales. */
function readTokens(): Map<string, string> {
  const source = read('src/styles/_tokens.scss').replace(/\/\/.*$/gm, '');
  const raw = new Map<string, string>();
  for (const [, name, value] of source.matchAll(/--([a-z0-9-]+)\s*:\s*([^;]+);/g)) {
    raw.set(name, value.trim());
  }
  const resolved = new Map<string, string>();
  const resolve = (name: string, seen: readonly string[] = []): string | null => {
    const value = raw.get(name);
    if (value === undefined || seen.includes(name)) {
      return null;
    }
    const reference = /^var\(--([a-z0-9-]+)\)$/.exec(value);
    return reference ? resolve(reference[1], [...seen, name]) : value;
  };
  for (const name of raw.keys()) {
    const value = resolve(name);
    if (value !== null && /^#[0-9a-f]{3,6}$/i.test(value)) {
      resolved.set(name, value);
    }
  }
  return resolved;
}

/** Texte de styles d'un fichier : SCSS entier, `styles:` et attributs `style` des gabarits. */
function styleText(path: string, source: string): string {
  if (path.endsWith('.scss')) {
    return source;
  }
  const blocks = [...source.matchAll(/styles:\s*`([\s\S]*?)`/g)].map((m) => m[1]);
  const inline = [...source.matchAll(/\sstyle="([^"]*)"/g)].map((m) => m[1]);
  return [...blocks, ...inline].join('\n');
}

function withoutComments(text: string): string {
  return text.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[^:])\/\/.*$/gm, '$1');
}

/** Fichiers à contrôler : application et styles, hors tests. */
function styledFiles(): { path: string; css: string }[] {
  return [
    ...filesUnder('src/app', ['.scss', '.ts', '.html']),
    ...filesUnder('src/styles', ['.scss']),
    'src/styles.scss',
  ]
    .filter((path) => !path.endsWith('.spec.ts'))
    .map((path) => ({ path, css: withoutComments(styleText(path, read(path))) }));
}

beforeAll(async () => {
  const specifier = 'node:fs';
  fs = (await import(/* @vite-ignore */ specifier)) as NodeFs;
  root = (globalThis as unknown as { process: { cwd(): string } }).process.cwd();
});

describe('design tokens', () => {
  it('defines the brand and surface tokens of the mockup', () => {
    const tokens = readTokens();
    expect(tokens.get('brand-primary')).toBe('#ed1c24');
    expect(tokens.get('brand-secondary')).toBe('#14163f');
    expect(tokens.get('nav-active-bg')).toBe('#3b1739');
    expect(tokens.get('surface-page')).toBe('#f6f7fb');
    expect(tokens.get('danger')).toBe('#c4141b');
    expect(tokens.get('neutral-bg')).toBe('#eceef8');
  });

  it('makes the focus ring token follow the secondary brand color', () => {
    expect(readTokens().get('focus-ring')).toBe(readTokens().get('brand-secondary'));
  });

  it('only uses tokens that exist in the contrast table', () => {
    const tokens = readTokens();
    for (const pair of CONTRAST_PAIRS) {
      expect(tokens.has(pair.foreground), `--${pair.foreground}`).toBe(true);
      expect(tokens.has(pair.background), `--${pair.background}`).toBe(true);
    }
  });

  it.each(CONTRAST_PAIRS.map((p) => [`${p.foreground} on ${p.background}`, p] as const))(
    'reaches WCAG AA for %s',
    (_label, pair) => {
      const tokens = readTokens();
      const ratio = contrastRatio(tokens.get(pair.foreground)!, tokens.get(pair.background)!);
      expect(
        ratio,
        `${pair.usage} : ${ratio.toFixed(2)}:1 (minimum ${pair.minimum ?? WCAG_AA_TEXT}:1)`,
      ).toBeGreaterThanOrEqual(pair.minimum ?? WCAG_AA_TEXT);
    },
  );
});

describe('styles', () => {
  it('writes no color value outside styles/_tokens.scss', () => {
    const offenders: string[] = [];
    for (const { path, css } of styledFiles()) {
      if (path.endsWith('_tokens.scss')) {
        continue;
      }
      const hex = css.match(/#[0-9a-fA-F]{3,8}\b/g) ?? [];
      const functions = css.match(/\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch)\(/g) ?? [];
      const named =
        css.match(
          /:\s*[^;{}]*?(?<![\w-])(?:white|black|red|green|blue|gray|grey|orange|yellow|purple)(?![\w-])/g,
        ) ?? [];
      for (const found of [...hex, ...functions, ...named]) {
        offenders.push(`${path} : ${found.trim()}`);
      }
    }
    expect(offenders).toEqual([]);
  });

  it('uses only logical CSS properties (no left/right, no float)', () => {
    const physical =
      /(?:(?:margin|padding|border)-(?:left|right)\b|(?:border-(?:top|bottom)-(?:left|right)-radius)|(?<![\w-])(?:left|right)\s*:|text-align\s*:\s*(?:left|right)|(?<![\w-])float\s*:)/g;
    const offenders: string[] = [];
    for (const { path, css } of styledFiles()) {
      for (const found of css.match(physical) ?? []) {
        offenders.push(`${path} : ${found}`);
      }
    }
    expect(offenders).toEqual([]);
  });
});
