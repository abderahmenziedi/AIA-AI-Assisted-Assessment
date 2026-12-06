/** Local development environment (ng serve → backend on localhost:8080). */
export const environment = {
  production: false,
  apiBaseUrl: 'http://localhost:8080/api/v1',
  wsUrl: 'ws://localhost:8080/ws',
  /**
   * ICE servers used to establish WebRTC media in a live interview room (B1).
   * STUN alone is sufficient on localhost and on a single local network.
   * Add a TURN relay entry to reach peers separated by restrictive NATs:
   * `{ urls: 'turn:host:3478', username: '...', credential: '...' }`.
   */
  webrtc: {
    iceServers: [{ urls: 'stun:stun.l.google.com:19302' }] as RTCIceServer[],
  },
};
