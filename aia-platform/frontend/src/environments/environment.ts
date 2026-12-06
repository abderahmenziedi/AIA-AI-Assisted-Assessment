/**
 * Production build environment.
 *
 * Locally and under Docker the SPA is served by nginx, which proxies /api and
 * /ws to the backend, so same-origin relative URLs are enough. Once deployed
 * the API lives on another host, so these two values are placeholder tokens
 * that `scripts/inject-env.js` rewrites in the built bundle from the
 * AIA_API_BASE_URL / AIA_WS_URL environment variables. That keeps the deployed
 * URL a platform setting instead of a source edit.
 */
export const environment = {
  production: true,
  apiBaseUrl: '__AIA_API_BASE_URL__',
  wsUrl: '__AIA_WS_URL__',
  /**
   * ICE servers used to establish WebRTC media in a live interview room (B1).
   * STUN alone works only when both peers can reach each other directly; on
   * production networks a TURN relay is required. Supply it at deploy time
   * (host, username and credential) rather than committing credentials here.
   */
  webrtc: {
    iceServers: [
      { urls: 'stun:stun.l.google.com:19302' },
      // Uncomment and fill in once a TURN server is provisioned:
      // { urls: 'turn:turn.example.com:3478', username: '', credential: '' },
    ] as RTCIceServer[],
  },
};
