/**
 * Language execution profiles. Each language maps to one pinned sandbox
 * image and fixed file/command conventions — adding a language is a code
 * change by design (architecture doc §14.4).
 *
 * Execution model: candidate code is a complete program reading stdin and
 * writing stdout ("program I/O" tests). The harness feeds each test case's
 * stdin and compares the normalized stdout with the expected output.
 */

export interface LanguageProfile {
  language: string;
  image: string;
  /** File the candidate source is written to inside /work. */
  sourceFile: string;
  /** Compile command, or null for interpreted languages. */
  compileCmd: string[] | null;
  /** Command executed once per test case (reads stdin, writes stdout). */
  runCmd: string[];
}

const PROFILES: Record<string, Omit<LanguageProfile, 'image'> & { imageEnv: string; defaultImage: string }> = {
  PYTHON: {
    language: 'PYTHON',
    imageEnv: 'RUNNER_IMAGE_PYTHON',
    defaultImage: 'python:3.12-alpine',
    sourceFile: 'main.py',
    compileCmd: null,
    runCmd: ['python3', '/work/main.py'],
  },
  JAVASCRIPT: {
    language: 'JAVASCRIPT',
    imageEnv: 'RUNNER_IMAGE_JAVASCRIPT',
    defaultImage: 'node:22-alpine',
    sourceFile: 'main.js',
    compileCmd: null,
    runCmd: ['node', '/work/main.js'],
  },
  JAVA: {
    language: 'JAVA',
    imageEnv: 'RUNNER_IMAGE_JAVA',
    defaultImage: 'eclipse-temurin:21-jdk-alpine',
    sourceFile: 'Main.java',
    compileCmd: ['javac', '-d', '/work', '/work/Main.java'],
    runCmd: ['java', '-XX:MaxRAMPercentage=75', '-cp', '/work', 'Main'],
  },
};

export function resolveProfile(language: string): LanguageProfile | null {
  const profile = PROFILES[language];
  if (!profile) {
    return null;
  }
  return {
    language: profile.language,
    image: process.env[profile.imageEnv] ?? profile.defaultImage,
    sourceFile: profile.sourceFile,
    compileCmd: profile.compileCmd,
    runCmd: profile.runCmd,
  };
}

export function supportedLanguages(): string[] {
  return Object.keys(PROFILES);
}
