package com.faforever.server.matchmaker;

import jakarta.inject.Qualifier;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// The `ExecutorService` every queue launches its matches' games on. Each launch blocks until its game started or
/// failed, so the executor must run them in parallel.
@Qualifier
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.TYPE})
@interface MatchLaunchExecutor {}
