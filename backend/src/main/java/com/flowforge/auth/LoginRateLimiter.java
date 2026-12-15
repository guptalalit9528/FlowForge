package com.flowforge.auth;

import java.time.Clock;
import java.util.Arrays;

import org.springframework.stereotype.Component;

@Component
public class LoginRateLimiter {

    private final int perBucketLimit;
    private static final int GLOBAL_LIMIT = 120;
    private final Clock clock;
    private final int[] attempted = new int[1024];
    private long window = Long.MIN_VALUE;
    private int total;

    @org.springframework.beans.factory.annotation.Autowired
    public LoginRateLimiter(Clock clock) { this(clock,12); }

    public LoginRateLimiter(Clock clock,int perBucketLimit) {
        this.perBucketLimit=perBucketLimit;
        this.clock = clock;
    }

    public synchronized boolean allow(String remoteAddress) {
        long minute = Math.floorDiv(clock.millis(), 60_000);
        if (minute > window) {
            Arrays.fill(attempted, 0);
            total = 0;
            window = minute;
        }
        int bucket = Math.floorMod(remoteAddress.hashCode(), attempted.length);
        if (attempted[bucket] >= perBucketLimit || total >= GLOBAL_LIMIT) {
            return false;
        }
        attempted[bucket]++;
        total++;
        return true;
    }
}
