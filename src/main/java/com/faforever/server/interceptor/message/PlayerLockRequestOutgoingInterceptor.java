package com.faforever.server.interceptor.message;

import com.faforever.server.config.MatchmakerProperties;
import com.faforever.server.interceptor.message.util.CompundRabbitMQOutgoingInterceptor;
import com.faforever.server.interceptor.message.util.ExpirationRabbitMQOutgoingInterceptor;
import com.faforever.server.interceptor.message.util.PersistentRabbitMQOutgoingInterceptor;
import com.faforever.server.interceptor.message.util.ReplyToRabbitMQOutgoingInterceptor;
import io.smallrye.common.annotation.Identifier;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.List;

/// The game service answers a lock request on the queue named in its `reply_to` property. A request expires once the
/// matchmaker counts it as unanswered, so the game service never grants a lock nobody waits for anymore.
@Singleton
@Identifier("player-lock-request")
public class PlayerLockRequestOutgoingInterceptor extends CompundRabbitMQOutgoingInterceptor {

    public PlayerLockRequestOutgoingInterceptor(
            @ConfigProperty(name = "mp.messaging.incoming.player-lock-response.queue.name") String queueName,
            MatchmakerProperties matchmakerProperties) {
        super(List.of(new ReplyToRabbitMQOutgoingInterceptor(queueName), new PersistentRabbitMQOutgoingInterceptor(),
                      new ExpirationRabbitMQOutgoingInterceptor(matchmakerProperties.lockRequestTimeout())));
    }

}
