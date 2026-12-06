#!/usr/bin/env node
/**
 * Injects deployment-time configuration into the built Angular bundle.
 *
 * When the SPA and the API share an origin (local docker-compose, or a single
 * VM behind a reverse proxy) a relative path is enough. Once they are split
 * across hosts the SPA must call the API by absolute URL. Baking that URL into
 * the source would mean editing a file and redeploying every time the backend
 * moves, so instead `environment.ts` holds placeholder tokens that this script
 * rewrites in `dist/` after `ng build`.
 *
 * Environment variables (both optional):
 *   AIA_API_BASE_URL  absolute API root, e.g. https://aia.example.com/api/v1
 *   AIA_WS_URL        absolute WebSocket URL, e.g. wss://aia.example.com/ws
 *
 * When a variable is absent the token is replaced with the same-origin default,
 * so a plain `npm run build` (or a local Docker build) still produces a working
 * bundle. The script fails the build if a token is left behind.
 */
const fs = require('fs');
const path = require('path');

const DIST = path.join(__dirname, '..', 'dist', 'frontend', 'browser');

const API_TOKEN = '__AIA_API_BASE_URL__';
const WS_TOKEN = '__AIA_WS_URL__';

/**
 * Reads an environment variable and normalises it for embedding in JavaScript.
 *
 * A newline here is not cosmetic: the value is written straight into a string
 * literal in the bundle, and a raw line break inside a quoted string is a
 * syntax error that stops the whole SPA from booting (the page renders blank
 * with only "Invalid or unexpected token" in the console).
 *
 * `vercel env add` reads its value from stdin, so a value piped in from a shell
 * arrives with a trailing newline attached. That is a property of how CI and
 * CLIs hand over values, not a reason to ship a broken bundle, so every value is
 * trimmed and then validated.
 */
function readEnv(name, fallback) {
  const raw = process.env[name];
  if (raw === undefined || raw.trim() === '') return fallback;

  const value = raw.replace(/[\r\n\t]+/g, '').trim();

  if (/\s/.test(value)) {
    console.error(`[inject-env] ${name} contains whitespace: ${JSON.stringify(value)}`);
    process.exit(1);
  }
  if (raw !== value) {
    console.warn(`[inject-env] ${name} had surrounding whitespace - trimmed`);
  }
  return value;
}

const replacements = [
  [API_TOKEN, readEnv('AIA_API_BASE_URL', '/api/v1')],
  [WS_TOKEN, readEnv('AIA_WS_URL', '/ws')],
];

// Last line of defence. The value is substituted inside a string literal, so any
// character that could terminate or escape that literal must be rejected rather
// than written out. A URL never legitimately contains quotes, backslashes,
// backticks, angle brackets or line breaks.
const UNSAFE = /[\r\n\t"'`\\<>\u0000-\u001f]/;

for (const [token, value] of replacements) {
  if (UNSAFE.test(value)) {
    console.error(
      `[inject-env] refusing to inject ${token}: value contains a character that ` +
        `would break a JavaScript string literal -> ${JSON.stringify(value)}`
    );
    process.exit(1);
  }
}

if (!fs.existsSync(DIST)) {
  console.error(`[inject-env] build output not found at ${DIST} - run "ng build" first`);
  process.exit(1);
}

/** Every JS file Angular emitted, at any depth. */
function jsFiles(dir) {
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) return jsFiles(full);
    return entry.name.endsWith('.js') ? [full] : [];
  });
}

let touched = 0;
for (const file of jsFiles(DIST)) {
  let source = fs.readFileSync(file, 'utf8');
  let changed = false;

  for (const [token, value] of replacements) {
    if (source.includes(token)) {
      source = source.split(token).join(value);
      changed = true;
    }
  }

  if (changed) {
    fs.writeFileSync(file, source);
    touched += 1;
  }
}

// A surviving token means the bundle would ship a broken base URL.
const leftovers = jsFiles(DIST).filter((file) =>
  fs.readFileSync(file, 'utf8').includes(API_TOKEN) ||
  fs.readFileSync(file, 'utf8').includes(WS_TOKEN));

if (leftovers.length > 0) {
  console.error('[inject-env] placeholder tokens remain in:');
  leftovers.forEach((f) => console.error(`  ${f}`));
  process.exit(1);
}

console.log('[inject-env] applied:');
replacements.forEach(([token, value]) => console.log(`  ${token} -> ${value}`));
console.log(`[inject-env] rewrote ${touched} file(s)`);
