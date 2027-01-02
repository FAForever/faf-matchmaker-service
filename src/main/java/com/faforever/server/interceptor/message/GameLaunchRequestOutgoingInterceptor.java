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

/// The game service answers a launch request on the queue named in its `reply_to` property. A request expires once
/// the matchmaker stopped waiting for the answer, so the game service never launches a match that was cancelled.
@Singleton
@Identifier("game-launch-request")
public class GameLaunchRequestOutgoingInterceptor extends CompundRabbitMQOutgoingInterceptor {

    public GameLaunchRequestOutgoingInterceptor(
            @ConfigProperty(name = "mp.messaging.incoming.game-launch-response.queue.name") String queueName,
            MatchmakerProperties matchmakerProperties) {
        super(List.of(new ReplyToRabbitMQOutgoingInterceptor(queueName), new PersistentRabbitMQOutgoingInterceptor(),
                      new ExpirationRabbitMQOutgoingInterceptor(matchmakerProperties.launch().requestTimeout())));
    }

}
