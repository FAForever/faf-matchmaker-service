package com.faforever.server.interceptor.message;

import com.faforever.server.interceptor.message.util.CompundRabbitMQOutgoingInterceptor;
import com.faforever.server.interceptor.message.util.ExpirationRabbitMQOutgoingInterceptor;
import com.faforever.server.interceptor.message.util.PersistentRabbitMQOutgoingInterceptor;
import com.faforever.server.interceptor.message.util.ReplyToRabbitMQOutgoingInterceptor;
import io.smallrye.common.annotation.Identifier;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.util.List;

@Singleton
@Identifier("player-lock-request")
public class PlayerLockRequestOutgoingInterceptor extends CompundRabbitMQOutgoingInterceptor {

    public PlayerLockRequestOutgoingInterceptor(
            @ConfigProperty(name = "mp.messaging.incoming.player-lock-response.queue.name") String queueName,
            @ConfigProperty(name = "faf.matchmaker-lock-duration")
            Duration lockDuration) {
        super(List.of(new ReplyToRabbitMQOutgoingInterceptor(queueName), new PersistentRabbitMQOutgoingInterceptor(),
                      new ExpirationRabbitMQOutgoingInterceptor(lockDuration)));
    }

}
