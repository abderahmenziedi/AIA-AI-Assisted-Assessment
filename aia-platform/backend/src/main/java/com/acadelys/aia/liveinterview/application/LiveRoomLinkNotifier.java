package com.acadelys.aia.liveinterview.application;

import java.time.LocalDateTime;

/**
 * Tells a candidate that their live interview room is open and gives them the link.
 *
 * <p>{@link Notice#roomUrl()} carries the raw room token. Adapters must deliver it to the
 * candidate and must never write it to logs, audit entries or events.</p>
 */
public interface LiveRoomLinkNotifier {

    void notifyLobbyOpen(Notice notice);

    /** Everything an adapter needs to write the message. */
    record Notice(
            String candidateEmail,
            String candidateName,
            String roomUrl,
            int durationMinutes,
            LocalDateTime linkExpiresAt) {
    }
}
