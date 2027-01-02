package com.faforever.server.matchmaker;

import jakarta.inject.Qualifier;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// The `ExecutorService` the players' queued matchmaker messages are handled on. Handling a message can wait for the
/// game service, so the executor must run the different players' messages in parallel.
@Qualifier
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.TYPE})
@interface PlayerMessageExecutor {}
