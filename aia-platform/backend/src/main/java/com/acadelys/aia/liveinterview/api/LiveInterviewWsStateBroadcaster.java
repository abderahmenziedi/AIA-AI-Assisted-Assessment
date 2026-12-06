package com.acadelys.aia.liveinterview.api;

import com.acadelys.aia.liveinterview.application.LiveInterviewBroadcasterPort;
import com.acadelys.aia.liveinterview.api.LiveInterviewWebSocketController.StateBroadcast;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import java.time.Clock;
import java.time.LocalDateTime;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Adapter that pushes live interview state changes to the STOMP room topic.
 *
 * <p>Depends only on the messaging template (not on the WebSocket controller)
 * to avoid an application-&gt;api bean cycle: the lifecycle service needs a
 * realtime outlet, and the WebSocket controller already depends on it.</p>
 */
@Component
public class LiveInterviewWsStateBroadcaster implements LiveInterviewBroadcasterPort {

    private final SimpMessagingTemplate messagingTemplate;
    private final Clock clock;

    public LiveInterviewWsStateBroadcaster(SimpMessagingTemplate messagingTemplate, Clock clock) {
        this.messagingTemplate = messagingTemplate;
        this.clock = clock;
    }

    @Override
    public void broadcastState(String interviewPublicId, LiveInterview interview) {
        LocalDateTime now = LocalDateTime.now(clock);
        messagingTemplate.convertAndSend("/topic/live/" + interviewPublicId + "/state",
                new StateBroadcast(
                        interview.getStatus(),
                        interview.getCurrentStepId(),
                        interview.elapsedMillis(now),
                        interview.remainingMillis(now),
                        now.toString()));
    }
}