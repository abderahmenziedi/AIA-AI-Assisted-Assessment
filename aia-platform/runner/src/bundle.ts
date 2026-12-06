/**
 * Test bundle parsing/validation (`aia-tests-v1`). Bundles are trusted
 * SYSTEM content authored by recruiters and stored in the aia-code bucket
 * — the candidate can never influence them — but parsing stays defensive
 * so a malformed bundle produces a clean SYSTEM_ERROR instead of a crash.
 *
 * Format:
 * {
 *   "format": "aia-tests-v1",
 *   "cases": [
 *     { "name": "adds two numbers", "hidden": false,
 *       "stdin": "1 2\n", "expectedStdout": "3\n" }
 *   ]
 * }
 */

export interface TestCase {
  name: string;
  hidden: boolean;
  stdin: string;
  expectedStdout: string;
}

export interface TestBundle {
  format: 'aia-tests-v1';
  cases: TestCase[];
}

export class BundleError extends Error {}

export function parseBundle(raw: string, maxCases: number): TestBundle {
  let parsed: unknown;
  try {
    // Tolerate a UTF-8 BOM — bundles authored on Windows often carry one.
    parsed = JSON.parse(raw.replace(/^\uFEFF/, ''));
  } catch {
    throw new BundleError('Test bundle is not valid JSON.');
  }
  if (typeof parsed !== 'object' || parsed === null) {
    throw new BundleError('Test bundle must be a JSON object.');
  }
  const doc = parsed as Record<string, unknown>;
  if (doc.format !== 'aia-tests-v1') {
    throw new BundleError(`Unsupported test bundle format: ${String(doc.format)}`);
  }
  if (!Array.isArray(doc.cases) || doc.cases.length === 0) {
    throw new BundleError('Test bundle has no test cases.');
  }
  if (doc.cases.length > maxCases) {
    throw new BundleError(`Test bundle exceeds the maximum of ${maxCases} cases.`);
  }
  const cases: TestCase[] = doc.cases.map((entry, index) => {
    if (typeof entry !== 'object' || entry === null) {
      throw new BundleError(`Test case ${index} is not an object.`);
    }
    const item = entry as Record<string, unknown>;
    if (typeof item.name !== 'string' || item.name.length === 0) {
      throw new BundleError(`Test case ${index} has no name.`);
    }
    if (typeof item.expectedStdout !== 'string') {
      throw new BundleError(`Test case '${item.name}' has no expectedStdout.`);
    }
    return {
      name: item.name,
      hidden: item.hidden === true,
      stdin: typeof item.stdin === 'string' ? item.stdin : '',
      expectedStdout: item.expectedStdout,
    };
  });
  return { format: 'aia-tests-v1', cases };
}

/**
 * Deterministic output comparison: trailing whitespace per line and
 * trailing newlines are ignored; everything else must match exactly.
 */
export function outputsMatch(actual: string, expected: string): boolean {
  return normalize(actual) === normalize(expected);
}

export function normalize(output: string): string {
  return output
    .replace(/\r\n/g, '\n')
    .split('\n')
    .map((line) => line.replace(/[ \t]+$/u, ''))
    .join('\n')
    .replace(/\n+$/u, '');
}
