# =============================================================================
# AIA code execution runner.
#
# The runner process itself runs as a non-root user and holds no secrets
# beyond its queue/storage credentials. It orchestrates SEPARATE, ephemeral,
# network-less sandbox containers through the Docker Engine API — candidate
# code never executes inside this image.
#
# The Docker socket is the one privileged dependency (mounted by compose).
# The group id of the socket differs per host, so local compose runs the
# container with the docker group via `group_add`.
# =============================================================================

FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json* ./
RUN npm ci || npm install
COPY tsconfig.json ./
COPY src ./src
RUN npm run build

FROM node:22-alpine
ENV NODE_ENV=production
WORKDIR /app
COPY package.json package-lock.json* ./
RUN (npm ci --omit=dev || npm install --omit=dev) && npm cache clean --force
COPY --from=build /app/dist ./dist
USER node
EXPOSE 8090
HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=5 \
  CMD wget -q -O /dev/null http://localhost:8090/healthz || exit 1
CMD ["node", "dist/index.js"]
