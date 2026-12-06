/**
 * Monaco editor worker entry. Local file so the Angular esbuild builder can
 * bundle it through `new Worker(new URL('./monaco-editor.worker', ...))` —
 * package-relative worker URLs are not resolvable at build time.
 */
// Resolves through the package export map ("./*.js" → "./esm/vs/*.js").
import 'monaco-editor/editor/editor.worker.js';
