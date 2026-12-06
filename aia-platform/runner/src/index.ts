/**
 * AIA secure code execution runner — entry point.
 *
 * A deliberately small, stateless worker: consume job → sandbox → publish
 * result. All authorization already happened in the backend; this process
 * receives only public run ids, storage refs and limits.
 */

import Docker from 'dockerode';
import { loadConfig } from './config.js';
import { executeJob } from './executor.js';
import { startHealthServer } from './health.js';
import { supportedLanguages, resolveProfile } from './languages.js';
import { log } from './logger.js';
import { ensureImage } from './sandbox.js';
import { QueueWorker } from './queue.js';
import { Storage } from './storage.js';

async function main(): Promise<void> {
  const config = loadConfig();
  const docker = new Docker({ socketPath: config.dockerSocket });
  const storage = new Storage(config);

  await docker.ping();
  log.info('Docker daemon reachable.', { socket: config.dockerSocket });

  // Pre-pull sandbox images so the first candidate run is not slow.
  for (const language of supportedLanguages()) {
    const profile = resolveProfile(language);
    if (profile) {
      try {
        await ensureImage(docker, profile.image);
      } catch (error) {
        log.warn('Image pre-pull failed (will retry on first job).', {
          image: profile.image, error: (error as Error).message,
        });
      }
    }
  }

  const worker = new QueueWorker(config, (request) =>
    executeJob(docker, storage, config, request));
  await worker.start();

  startHealthServer(config.healthPort, docker, () => worker.connected);
  log.info('Runner ready.', { languages: supportedLanguages(), prefetch: config.prefetch });
}

main().catch((error: Error) => {
  log.error('Runner failed to start.', { error: error.message });
  process.exit(1);
});
