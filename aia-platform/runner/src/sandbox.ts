/**
 * Docker sandbox primitives (architecture doc §14.4). One ephemeral
 * container per run:
 *
 *   - no network (NetworkMode 'none')
 *   - hard memory limit, no swap headroom, one CPU, bounded PIDs
 *   - all capabilities dropped, no-new-privileges, read-only root FS
 *   - writable space only via size-capped tmpfs (/work, /tmp)
 *   - non-root user
 *   - always force-removed afterwards, success or failure
 *
 * Files are injected through `cat > file` execs (no bind mounts, no volumes,
 * no docker cp), and programs run through execs with piped stdin, a
 * wall-clock timeout and an output byte cap.
 */

import Docker from 'dockerode';
import type { Container } from 'dockerode';
import { PassThrough } from 'node:stream';
import { log } from './logger.js';

export interface ExecOutcome {
  exitCode: number;
  stdout: string;
  stderr: string;
  durationMs: number;
  timedOut: boolean;
  outputExceeded: boolean;
}

export interface SandboxLimits {
  timeLimitSec: number;
  memoryLimitMb: number;
  maxOutputBytes: number;
}

const SANDBOX_USER = '1000:1000';
const PIDS_LIMIT = 128;
const NANO_CPUS = 1_000_000_000; // exactly one CPU

export class Sandbox {
  private constructor(
    private readonly container: Container,
    private readonly limits: SandboxLimits,
  ) {}

  static async create(docker: Docker, image: string, limits: SandboxLimits,
      lifetimeSec: number): Promise<Sandbox> {
    const memoryBytes = limits.memoryLimitMb * 1024 * 1024;
    const container = await docker.createContainer({
      Image: image,
      Cmd: ['/bin/sh', '-c', `sleep ${Math.max(lifetimeSec, 30)}`],
      WorkingDir: '/work',
      User: SANDBOX_USER,
      Env: ['HOME=/work'],
      NetworkDisabled: true,
      HostConfig: {
        NetworkMode: 'none',
        Memory: memoryBytes,
        MemorySwap: memoryBytes, // swap == memory → no swap headroom
        NanoCpus: NANO_CPUS,
        PidsLimit: PIDS_LIMIT,
        CapDrop: ['ALL'],
        SecurityOpt: ['no-new-privileges'],
        ReadonlyRootfs: true,
        AutoRemove: false,
        Tmpfs: {
          '/work': 'rw,exec,size=64m,uid=1000,gid=1000',
          '/tmp': 'rw,exec,size=32m,uid=1000,gid=1000',
        },
      },
    });
    await container.start();
    return new Sandbox(container, limits);
  }

  /** Writes one file into /work through a `cat` exec (content via stdin). */
  async writeFile(fileName: string, content: string): Promise<void> {
    const outcome = await this.exec(
      ['/bin/sh', '-c', `cat > /work/${fileName}`],
      content,
      30,
    );
    if (outcome.exitCode !== 0) {
      throw new Error(`Failed to stage ${fileName} in the sandbox (exit ${outcome.exitCode}).`);
    }
  }

  /**
   * Runs one command with piped stdin, a wall-clock timeout and an output
   * cap. On timeout or output overflow the whole container is killed —
   * the run is over anyway and this reliably terminates the process tree.
   */
  async exec(cmd: string[], stdin: string,
      timeoutSecOverride?: number): Promise<ExecOutcome> {
    const timeoutMs = (timeoutSecOverride ?? this.limits.timeLimitSec) * 1000;
    const exec = await this.container.exec({
      Cmd: cmd,
      AttachStdin: true,
      AttachStdout: true,
      AttachStderr: true,
      WorkingDir: '/work',
    });

    const startedAt = Date.now();
    const stream = await exec.start({ hijack: true, stdin: true });

    let stdout = '';
    let stderr = '';
    let bytes = 0;
    let timedOut = false;
    let outputExceeded = false;

    const stdoutSink = new PassThrough();
    const stderrSink = new PassThrough();
    this.container.modem.demuxStream(stream, stdoutSink, stderrSink);

    const collect = (sink: PassThrough, append: (chunk: string) => void) => {
      sink.on('data', (chunk: Buffer) => {
        bytes += chunk.length;
        if (bytes > this.limits.maxOutputBytes) {
          if (!outputExceeded) {
            outputExceeded = true;
            void this.kill();
          }
          return;
        }
        append(chunk.toString('utf-8'));
      });
    };
    collect(stdoutSink, (chunk) => { stdout += chunk; });
    collect(stderrSink, (chunk) => { stderr += chunk; });

    stream.write(stdin);
    stream.end();

    await new Promise<void>((resolve) => {
      const timer = setTimeout(() => {
        timedOut = true;
        void this.kill();
      }, timeoutMs);
      const done = () => {
        clearTimeout(timer);
        resolve();
      };
      stream.on('end', done);
      stream.on('close', done);
      stream.on('error', done);
    });

    const durationMs = Date.now() - startedAt;
    let exitCode = -1;
    try {
      const inspect = await exec.inspect();
      exitCode = inspect.ExitCode ?? -1;
    } catch {
      // Container already gone (killed on timeout/overflow).
    }
    return { exitCode, stdout, stderr, durationMs, timedOut, outputExceeded };
  }

  /** True when the kernel OOM-killed a process of this container. */
  async wasOomKilled(): Promise<boolean> {
    try {
      const info = await this.container.inspect();
      return info.State.OOMKilled === true;
    } catch {
      return false;
    }
  }

  private async kill(): Promise<void> {
    try {
      await this.container.kill();
    } catch {
      // Already stopped — fine.
    }
  }

  async destroy(): Promise<void> {
    try {
      await this.container.remove({ force: true });
    } catch (error) {
      log.warn('Sandbox container removal failed.', {
        error: (error as Error).message,
      });
    }
  }
}

/** Makes sure the sandbox image exists locally, pulling it when missing. */
export async function ensureImage(docker: Docker, image: string): Promise<void> {
  try {
    await docker.getImage(image).inspect();
    return;
  } catch {
    log.info('Pulling sandbox image.', { image });
  }
  await new Promise<void>((resolve, reject) => {
    docker.pull(image, (pullError: Error | null, stream: NodeJS.ReadableStream) => {
      if (pullError) {
        reject(pullError);
        return;
      }
      docker.modem.followProgress(stream, (doneError: Error | null) =>
        doneError ? reject(doneError) : resolve(),
      );
    });
  });
  log.info('Sandbox image ready.', { image });
}
