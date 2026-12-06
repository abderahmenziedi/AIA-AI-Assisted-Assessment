import { describe, expect, it } from 'vitest';
import { BundleError, normalize, outputsMatch, parseBundle } from '../src/bundle.js';

const VALID = JSON.stringify({
  format: 'aia-tests-v1',
  cases: [
    { name: 'adds', hidden: false, stdin: '1 2\n', expectedStdout: '3\n' },
    { name: 'edge', hidden: true, stdin: '0 0\n', expectedStdout: '0\n' },
  ],
});

describe('parseBundle', () => {
  it('parses a valid aia-tests-v1 bundle', () => {
    const bundle = parseBundle(VALID, 100);
    expect(bundle.cases).toHaveLength(2);
    expect(bundle.cases[0]).toEqual({
      name: 'adds', hidden: false, stdin: '1 2\n', expectedStdout: '3\n',
    });
    expect(bundle.cases[1]?.hidden).toBe(true);
  });

  it('rejects invalid JSON', () => {
    expect(() => parseBundle('not json', 100)).toThrow(BundleError);
  });

  it('tolerates a UTF-8 BOM (Windows-authored bundles)', () => {
    const bundle = parseBundle('\uFEFF' + VALID, 100);
    expect(bundle.cases).toHaveLength(2);
  });

  it('rejects unknown formats', () => {
    expect(() => parseBundle(JSON.stringify({ format: 'v2', cases: [] }), 100))
      .toThrow(/Unsupported test bundle format/);
  });

  it('rejects empty case lists', () => {
    expect(() => parseBundle(JSON.stringify({ format: 'aia-tests-v1', cases: [] }), 100))
      .toThrow(/no test cases/);
  });

  it('rejects bundles above the case cap', () => {
    const cases = Array.from({ length: 3 }, (_, index) => ({
      name: `c${index}`, stdin: '', expectedStdout: '',
    }));
    expect(() => parseBundle(JSON.stringify({ format: 'aia-tests-v1', cases }), 2))
      .toThrow(/maximum of 2 cases/);
  });

  it('rejects cases without a name or expected output', () => {
    expect(() => parseBundle(JSON.stringify({
      format: 'aia-tests-v1', cases: [{ stdin: '' }],
    }), 100)).toThrow(/has no name/);
    expect(() => parseBundle(JSON.stringify({
      format: 'aia-tests-v1', cases: [{ name: 'x' }],
    }), 100)).toThrow(/no expectedStdout/);
  });

  it('defaults hidden=false and stdin empty', () => {
    const bundle = parseBundle(JSON.stringify({
      format: 'aia-tests-v1', cases: [{ name: 'x', expectedStdout: 'y' }],
    }), 100);
    expect(bundle.cases[0]?.hidden).toBe(false);
    expect(bundle.cases[0]?.stdin).toBe('');
  });
});

describe('output comparison', () => {
  it('ignores trailing whitespace per line and trailing newlines', () => {
    expect(outputsMatch('3 \n', '3\n')).toBe(true);
    expect(outputsMatch('3\n\n\n', '3')).toBe(true);
    expect(outputsMatch('a\r\nb\r\n', 'a\nb\n')).toBe(true);
  });

  it('is exact otherwise', () => {
    expect(outputsMatch('3', '4')).toBe(false);
    expect(outputsMatch('a\nb', 'a\n b')).toBe(false);
    expect(outputsMatch(' 3', '3')).toBe(false);
  });

  it('normalizes deterministically', () => {
    expect(normalize('x\t \ny  \n\n')).toBe('x\ny');
  });
});
