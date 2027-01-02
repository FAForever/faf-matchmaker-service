package com.faforever.server.interceptor.message;

import com.faforever.server.config.MatchmakerProperties;
import com.rabbitmq.client.AMQP;
import io.smallrye.reactive.messaging.rabbitmq.OutgoingRabbitMQMetadata;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GameLaunchRequestOutgoingInterceptorTest {

    private static final String REPLY_QUEUE = "matchmaker.message.launch.response.shared";

    @Test
    void testRequestExpiresAfterRequestTimeout() {
        MatchmakerProperties matchmakerProperties = mock();
        MatchmakerProperties.Launch launchProperties = mock();
        when(matchmakerProperties.launch()).thenReturn(launchProperties);
        when(launchProperties.requestTimeout()).thenReturn(Duration.ofSeconds(10));
        GameLaunchRequestOutgoingInterceptor interceptor = new GameLaunchRequestOutgoingInterceptor(REPLY_QUEUE,
                                                                                                    matchmakerProperties);

        AMQP.BasicProperties properties = interceptor.beforeMessageSend(Message.of("request"))
                                                     .getMetadata(OutgoingRabbitMQMetadata.class)
                                                     .orElseThrow()
                                                     .getProperties();

        assertEquals("10000", properties.getExpiration());
        assertEquals(REPLY_QUEUE, properties.getReplyTo());
        assertEquals(2, properties.getDeliveryMode());
    }
}
