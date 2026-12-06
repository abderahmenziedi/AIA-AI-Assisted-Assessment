package com.acadelys.aia.notification;

import com.acadelys.aia.liveinterview.application.LiveRoomLinkNotifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Fallback used while mail is disabled (the default). Nothing is sent; the log records that
 * a room link was issued, without the link itself.
 */
@Component
@ConditionalOnProperty(prefix = "aia.mail", name = "enabled", havingValue = "false", matchIfMissing = true)
public class LogLiveRoomLinkNotifier implements LiveRoomLinkNotifier {

    private static final Logger log = LoggerFactory.getLogger(LogLiveRoomLinkNotifier.class);

    @Override
    public void notifyLobbyOpen(Notice notice) {
        log.info("Live room link issued for a candidate (mail disabled, nothing sent), expires {}.",
                notice.linkExpiresAt());
    }
}
