package com.devdocs.mcp.tools.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    private final AtomicLong now = new AtomicLong(-5);
    private final RateLimiter limiter = new RateLimiter(2, Duration.ofSeconds(60), now::get);

    @Test
    void allowsCallsAgainWhenTheOldestLeavesTheWindow() {
        assertThat(limiter.tryAcquire()).isZero();
        advance(20);
        assertThat(limiter.tryAcquire()).isZero();
        advance(10);
        assertThat(limiter.tryAcquire()).isEqualTo(Duration.ofSeconds(30));
        advance(30);
        assertThat(limiter.tryAcquire()).isZero();
        assertThat(limiter.tryAcquire()).isEqualTo(Duration.ofSeconds(20));
    }

    @Test
    void rejectedCallsDoNotExtendTheWait() {
        limiter.tryAcquire();
        limiter.tryAcquire();
        for (int second = 0; second < 59; second++) {
            assertThat(limiter.tryAcquire()).isPositive();
            advance(1);
        }
        advance(1);
        assertThat(limiter.tryAcquire()).isZero();
    }

    @Test
    void allowsNoCallsDuringPause() {
        limiter.pause(Duration.ofSeconds(100));
        limiter.pause(Duration.ofSeconds(10));
        advance(40);
        assertThat(limiter.tryAcquire()).isEqualTo(Duration.ofSeconds(60));
        advance(60);
        assertThat(limiter.tryAcquire()).isZero();
    }

    @Test
    void refusesLimitBelowOne() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new RateLimiter(0, Duration.ofSeconds(60), now::get));
    }

    private void advance(int seconds) {
        now.addAndGet(Duration.ofSeconds(seconds).toNanos());
    }
}
