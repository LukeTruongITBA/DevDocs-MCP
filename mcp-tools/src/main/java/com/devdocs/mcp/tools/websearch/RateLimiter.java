package com.devdocs.mcp.tools.websearch;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

/** Allows a number of calls in any window of the given length. */
class RateLimiter {

    private final int limit;
    private final long windowNanos;
    private final LongSupplier nanoClock;
    private final Deque<Long> allowedCalls = new ArrayDeque<>();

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
        while (!allowedCalls.isEmpty() && now - allowedCalls.peekFirst() >= windowNanos) {
            allowedCalls.removeFirst();
        }
        if (allowedCalls.size() < limit) {
            allowedCalls.addLast(now);
            return Duration.ZERO;
        }
        return Duration.ofNanos(windowNanos - (now - allowedCalls.peekFirst()));
    }
}
