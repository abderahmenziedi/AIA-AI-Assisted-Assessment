/**
 * Live Interview module (phase P14).
 *
 * <p>Adds a real-time interview mode: recruiter + candidate meet in a virtual
 * room with browser-to-browser WebRTC audio/video, STOMP signaling, a
 * server-authoritative lifecycle, chat, structured interviewer notes and
 * a live view of the existing assessment session (steps, questions, code).</p>
 *
 * <p>Integration surface: this module reuses P7 sessions, P8 code runner,
 * P9 scoring, P10 workspace and P3 security/RBAC/tenancy. It NEVER duplicates
 * these subsystems.</p>
 *
 * <p>Lifecycle: SCHEDULED &rarr; LOBBY &rarr; LIVE &rarr; PAUSED &rarr; LIVE
 * &rarr; COMPLETED. Also CANCELLED and EXPIRED. Every transition is
 * server-validated and audited.</p>
 */
package com.acadelys.aia.liveinterview;
