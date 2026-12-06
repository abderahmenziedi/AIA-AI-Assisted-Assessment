import { afterEach, describe, expect, it } from 'vitest';
import { resolveProfile, supportedLanguages } from '../src/languages.js';

describe('language profiles', () => {
  afterEach(() => {
    delete process.env.RUNNER_IMAGE_PYTHON;
  });

  it('supports PYTHON, JAVASCRIPT and JAVA', () => {
    expect(supportedLanguages().sort()).toEqual(['JAVA', 'JAVASCRIPT', 'PYTHON']);
  });

  it('returns null for languages without a sandbox image', () => {
    expect(resolveProfile('GO')).toBeNull();
    expect(resolveProfile('SQL')).toBeNull();
    expect(resolveProfile('anything')).toBeNull();
  });

  it('pins one image, source file and commands per language', () => {
    const python = resolveProfile('PYTHON');
    expect(python).toMatchObject({
      image: 'python:3.12-alpine',
      sourceFile: 'main.py',
      compileCmd: null,
      runCmd: ['python3', '/work/main.py'],
    });

    const java = resolveProfile('JAVA');
    expect(java?.compileCmd).toEqual(['javac', '-d', '/work', '/work/Main.java']);
    expect(java?.runCmd).toContain('Main');
  });

  it('allows overriding the image through the environment', () => {
    process.env.RUNNER_IMAGE_PYTHON = 'python:3.13-alpine';
    expect(resolveProfile('PYTHON')?.image).toBe('python:3.13-alpine');
  });
});
