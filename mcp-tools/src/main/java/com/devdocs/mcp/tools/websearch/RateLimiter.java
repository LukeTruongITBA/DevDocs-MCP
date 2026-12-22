package com.devdocs.mcp.tools.websearch;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

/** Allows a number of calls in any window of the given length, and none during a pause. */
class RateLimiter {

    private final int limit;
    private final long windowNanos;
    private final LongSupplier nanoClock;
    private final Deque<Long> allowedCalls = new ArrayDeque<>();
    private long pauseStart;
    private long pauseNanos;

    RateLimiter(int limit, Duration window, LongSupplier nanoClock) {
        if (limit < 1) {
            throw new IllegalArgumentException("The rate limit must be at least 1, but is " + limit);
        }
        this.limit = limit;
        this.windowNanos = window.toNanos();
        this.nanoClock = nanoClock;
    }

    /** Returns zero and counts the call if it is allowed, otherwise the time until the next call is allowed. */
    synchronized Duration tryAcquire() {
        long now = nanoClock.getAsLong();
        long pauseLeft = pauseNanos - (now - pauseStart);
        if (pauseNanos > 0 && pauseLeft > 0) {
            return Duration.ofNanos(pauseLeft);
        }
        pauseNanos = 0;
        while (!allowedCalls.isEmpty() && now - allowedCalls.peekFirst() >= windowNanos) {
            allowedCalls.removeFirst();
        }
        if (allowedCalls.size() < limit) {
            allowedCalls.addLast(now);
            return Duration.ZERO;
        }
        return Duration.ofNanos(windowNanos - (now - allowedCalls.peekFirst()));
    }

    /** Allows no calls for the given time. A pause that lasts longer stays in force. */
    synchronized void pause(Duration length) {
        long now = nanoClock.getAsLong();
        if (length.toNanos() > pauseNanos - (now - pauseStart)) {
            pauseStart = now;
            pauseNanos = length.toNanos();
        }
    }
}
