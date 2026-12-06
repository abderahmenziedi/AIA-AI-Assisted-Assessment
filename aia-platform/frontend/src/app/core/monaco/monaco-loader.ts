/**
 * Lazy Monaco loader (architecture doc §12.2 — `core/monaco/`).
 *
 * Monaco is heavy, so it is NEVER part of the initial bundle: the dynamic
 * `import()` below puts it in its own lazy chunk, loaded once on first use
 * (a CODE/DEBUG question) and reused afterwards. The editor worker is
 * bundled through the standard `new Worker(new URL(...))` pattern that the
 * Angular esbuild builder understands.
 */

// The monaco namespace type only — erased at runtime, costs nothing.
import type * as Monaco from 'monaco-editor';

export type MonacoApi = typeof Monaco;

let monacoPromise: Promise<MonacoApi> | null = null;

interface MonacoWindow {
  MonacoEnvironment?: {
    getWorker: () => Worker;
  };
}

/**
 * Monaco's stylesheet is served as a static file (public/monaco) and linked
 * only when the editor is first needed, so it never weighs on the initial
 * bundle. Without it the editor renders unstyled: code spills out of its box.
 */
const MONACO_STYLESHEET = '/monaco/editor.main.css';

function ensureMonacoStylesheet(): void {
  if (document.querySelector('link[data-monaco-styles]')) {
    return;
  }
  const link = document.createElement('link');
  link.rel = 'stylesheet';
  link.href = MONACO_STYLESHEET;
  link.dataset['monacoStyles'] = 'true';
  document.head.appendChild(link);
}

/** Loads (once) and returns the Monaco API. Rejects when offline/blocked. */
export function loadMonaco(): Promise<MonacoApi> {
  if (!monacoPromise) {
    ensureMonacoStylesheet();
    (self as MonacoWindow).MonacoEnvironment = {
      getWorker: () =>
        new Worker(new URL('./monaco-editor.worker', import.meta.url), {
          type: 'module',
        }),
    };
    monacoPromise = import('monaco-editor').then((monaco) => monaco);
  }
  return monacoPromise;
}

/** Maps AIA code-task languages to Monaco language ids. */
export function monacoLanguageId(language: string): string {
  switch (language) {
    case 'PYTHON':
      return 'python';
    case 'JAVASCRIPT':
      return 'javascript';
    case 'TYPESCRIPT':
      return 'typescript';
    case 'JAVA':
      return 'java';
    case 'CSHARP':
      return 'csharp';
    case 'GO':
      return 'go';
    case 'SQL':
      return 'sql';
    default:
      return 'plaintext';
  }
}
