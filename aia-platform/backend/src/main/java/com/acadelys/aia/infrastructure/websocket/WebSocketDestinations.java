package com.acadelys.aia.infrastructure.websocket;

/**
 * STOMP destination conventions (architecture doc §15.1).
 *
 * <p>Future topic families (implemented by their owning phases — every
 * SUBSCRIBE will be authorized per destination, never by obscurity):</p>
 *
 * <ul>
 *   <li>{@code /topic/sessions/{sessionId}/state} — session state + server timer sync</li>
 *   <li>{@code /topic/sessions/{sessionId}/executions} — code execution status</li>
 *   <li>{@code /topic/live/{roomId}/presence|chat|code|state} — live interview room</li>
 *   <li>{@code /topic/orgs/{orgId}/sessions/{sessionId}/monitor} — recruiter monitoring</li>
 *   <li>{@code /user/queue/notifications} — per-user notifications</li>
 *   <li>{@code /user/queue/session-acks} — auto-save acknowledgments</li>
 * </ul>
 *
 * <p>Every message uses the versioned envelope
 * {@code {type, v, seq, ts, correlationId, payload}}; payloads carry facts
 * and public IDs, never authorization-sensitive detail (§15.2).</p>
 */
public final class WebSocketDestinations {

    public static final String TOPIC_PREFIX = "/topic";
    public static final String QUEUE_PREFIX = "/queue";
    public static final String APP_PREFIX = "/app";
    public static final String USER_PREFIX = "/user";

    private WebSocketDestinations() {
    }
}
