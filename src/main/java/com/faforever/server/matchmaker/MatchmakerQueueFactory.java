package com.faforever.server.matchmaker;

import com.faforever.server.matchmaker.dto.QueueInfo;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor
class MatchmakerQueueFactory {

    private static final ScopedValue<QueueInfo> QUEUE_INFO = ScopedValue.newInstance();

    private final Instance<MatchmakerQueue> queueInstance;

    @Produces
    @Dependent
    static QueueInfo queueMemberSetup() {
        return QUEUE_INFO.orElseThrow(
                () -> new IllegalStateException(
                        "queueMemberSetup can only be injected while a queue is being created"));
    }

    MatchmakerQueue create(QueueInfo queueInfo) {
        return ScopedValue.where(QUEUE_INFO, queueInfo).call(queueInstance::get);
    }

    void destroy(MatchmakerQueue queue) {
        queueInstance.destroy(queue);
    }
}
