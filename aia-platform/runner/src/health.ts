/**
 * Liveness/readiness endpoint for orchestration (compose healthcheck).
 * GET /healthz → 200 {"status":"UP", ...} when the queue consumer is
 * connected and the Docker daemon answers; 503 otherwise.
 */

import { createServer, type Server } from 'node:http';
import type Docker from 'dockerode';
import { log } from './logger.js';

export function startHealthServer(port: number, docker: Docker,
    isQueueConnected: () => boolean): Server {
  const server = createServer((request, response) => {
    if (request.url !== '/healthz') {
      response.writeHead(404).end();
      return;
    }
    void (async () => {
      let dockerUp = false;
      try {
        await docker.ping();
        dockerUp = true;
      } catch {
        dockerUp = false;
      }
      const queueUp = isQueueConnected();
      const up = dockerUp && queueUp;
      response
        .writeHead(up ? 200 : 503, { 'content-type': 'application/json' })
        .end(JSON.stringify({
          status: up ? 'UP' : 'DOWN',
          docker: dockerUp ? 'UP' : 'DOWN',
          queue: queueUp ? 'UP' : 'DOWN',
        }));
    })();
  });
  server.listen(port, () => log.info('Health endpoint listening.', { port }));
  return server;
}
