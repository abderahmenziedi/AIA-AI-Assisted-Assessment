// Finds JavaScript files in the Angular build output that fail to PARSE.
// Import errors other than SyntaxError are ignored - we only care about
// modules the browser would refuse to load.
import { readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const dir = process.argv[2];

function walk(d) {
  return readdirSync(d, { withFileTypes: true }).flatMap((e) => {
    const full = join(d, e.name);
    if (e.isDirectory()) return walk(full);
    return e.name.endsWith('.js') ? [full] : [];
  });
}

const files = walk(dir);
let bad = 0;

for (const f of files) {
  try {
    await import(pathToFileURL(f).href);
  } catch (err) {
    if (err instanceof SyntaxError) {
      bad++;
      console.log('SYNTAX ERROR ::', f.replace(dir, ''));
      console.log('   ', err.message.split('\n')[0]);
    }
  }
}

console.log(`\nscanned ${files.length} file(s), ${bad} with a syntax error`);
