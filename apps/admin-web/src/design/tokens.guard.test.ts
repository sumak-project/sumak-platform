import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { describe, expect, it } from 'vitest';

/**
 * UI-GUIDE rule 1: no raw colors, font sizes or font names outside src/design/.
 * Exceptions must be listed here with a reason; an empty list is the goal.
 */
const ALLOWED: { file: string; pattern: RegExp; reason: string }[] = [];

const SRC = join(import.meta.dirname, '..');

function walk(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? walk(path) : [path];
  });
}

const files = walk(SRC)
  .filter((f) => /\.(module\.css|tsx)$/.test(f) && !/\.test\.tsx?$/.test(f))
  .filter((f) => !relative(SRC, f).startsWith('design/'));

const stripCssComments = (text: string) => text.replace(/\/\*[\s\S]*?\*\//g, '');

// A hex color is # followed by 3, 4, 6 or 8 hex digits and then a non-word char (avoids ids like #root, &#39;).
const HEX = /(?<![&\w])#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{3,4})(?![\w-])/g;
const COLOR_FN = /\b(?:rgba?|hsla?)\(/g;
const FONT_SIZE_PX = /font-size\s*:\s*[^;{}]*\d+(?:\.\d+)?px/g;
const FONT_FAMILY = /font-family\s*:\s*(?!\s*var\()[^;{}]+/g;
const FONT_SHORTHAND = /\bfont\s*:\s*(?!\s*(?:inherit|var\())[^;{}]+/g;
const JSX_STYLE_COLOR = /(?:color|background(?:Color)?|fill|stroke|fontSize|fontFamily)\s*[:=]\s*['"{`]\s*(?:#|rgb|hsl|\d+px|[A-Za-z ]+,)/g;

interface Hit { file: string; line: number; text: string; rule: string }

function scan(file: string): Hit[] {
  const raw = readFileSync(file, 'utf8');
  const css = file.endsWith('.css');
  const text = css ? stripCssComments(raw) : raw;
  const hits: Hit[] = [];
  const rules: [string, RegExp][] = css
    ? [['hex color', HEX], ['rgb/hsl literal', COLOR_FN], ['px font-size', FONT_SIZE_PX], ['font-family name', FONT_FAMILY], ['font shorthand', FONT_SHORTHAND]]
    : [['hex color', HEX], ['rgb/hsl literal', COLOR_FN], ['inline style raw value', JSX_STYLE_COLOR]];
  for (const [rule, regex] of rules) {
    for (const match of text.matchAll(regex)) {
      const index = match.index ?? 0;
      // rgb()/hsl() are tolerated only inside color-mix(), which mixes token variables.
      if (rule === 'rgb/hsl literal' && /color-mix\([^;]*$/.test(text.slice(Math.max(0, index - 60), index))) continue;
      const line = text.slice(0, index).split('\n').length;
      hits.push({ file: relative(SRC, file), line, text: match[0].trim(), rule });
    }
  }
  return hits.filter((hit) => !ALLOWED.some((a) => a.file === hit.file && a.pattern.test(hit.text)));
}

describe('design token guard (UI-GUIDE rule 1)', () => {
  it('scans a non-trivial set of files', () => {
    expect(files.length).toBeGreaterThan(20);
  });

  it('has no raw colors, px font sizes or font names outside src/design/', () => {
    const hits = files.flatMap(scan);
    const report = hits.map((h) => `${h.file}:${h.line} [${h.rule}] ${h.text}`);
    expect(report).toEqual([]);
  });

  it('detects violations (guard self-test)', () => {
    const sample = 'a { color: #fff; font-size: 14px; font-family: Arial, sans-serif; background: rgb(0 0 0); }';
    expect(sample.match(HEX)).toHaveLength(1);
    expect(sample.match(FONT_SIZE_PX)).toHaveLength(1);
    expect(sample.match(FONT_FAMILY)).toHaveLength(1);
    expect(sample.match(COLOR_FN)).toHaveLength(1);
    expect('a { font-size: var(--text-md); font-family: var(--font-sans); }'.match(FONT_SIZE_PX)).toBeNull();
    expect('a { font-family: var(--font-sans); }'.match(FONT_FAMILY)).toBeNull();
  });
});
