package com.acadelys.aia.liveinterview.application;

import com.acadelys.aia.liveinterview.domain.LiveInterview;

/**
 * Outbound port for pushing live interview state changes to connected
 * clients over WebSocket/STOMP.
 *
 * <p>Kept in the application layer so the lifecycle service can notify
 * the realtime channel without depending on WebSocket infrastructure.</p>
 */
public interface LiveInterviewBroadcasterPort {

    /**
     * Broadcasts the current interview state to subscribed room clients.
     *
     * @param interviewPublicId the room public id (topic root)
     * @param interview         the interview whose state must be pushed
     */
    void broadcastState(String interviewPublicId, LiveInterview interview);
}