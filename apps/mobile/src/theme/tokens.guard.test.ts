import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative, sep } from 'node:path';
import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..');
const THEME_DIR = join(SRC, 'theme') + sep;

function files(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? files(path) : /\.(ts|tsx)$/.test(name) && !/\.test\./.test(name) ? [path] : [];
  });
}

const sources = files(SRC)
  .filter((file) => !file.startsWith(THEME_DIR))
  .map((file) => ({ name: relative(SRC, file), text: readFileSync(file, 'utf8') }));

describe('raw values guard (UI-GUIDE rule 1)', () => {
  it('finds source files to check', () => expect(sources.length).toBeGreaterThan(20));

  it('has no hex or rgb colors outside src/theme', () => {
    const hits = sources.filter(({ text }) => /#[0-9a-fA-F]{3,8}\b|rgba?\(/.test(text.replace(/\/\/.*$/gm, '')));
    expect(hits.map((h) => h.name)).toEqual([]);
  });

  it('has no numeric fontSize outside src/theme', () => {
    const hits = sources.filter(({ text }) => /fontSize:\s*\d/.test(text));
    expect(hits.map((h) => h.name)).toEqual([]);
  });

  it('does not use System.out-style logging of tokens', () => {
    const hits = sources.filter(({ text }) => /console\.(log|debug|info)\(/.test(text));
    expect(hits.map((h) => h.name)).toEqual([]);
  });
});
