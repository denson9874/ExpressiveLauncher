package dev.launcher.expressive.feed;

import static com.google.common.truth.Truth.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.Test;

public final class SignatureTransactProxyTest {

    @Test
    public void authorizedCaller_isCachedWithinTtl() {
        final AtomicInteger verifierCalls = new AtomicInteger();
        final AtomicLong nowMs = new AtomicLong(1_000L);
        final SignatureTransactProxy proxy = new SignatureTransactProxy(
                null,
                uid -> {
                    verifierCalls.incrementAndGet();
                    return uid == 10_234;
                },
                nowMs::get,
                60_000L,
                16);

        assertThat(proxy.isAuthorizedCallerUid(10_234)).isTrue();
        assertThat(proxy.isAuthorizedCallerUid(10_234)).isTrue();
        nowMs.addAndGet(59_999L);
        assertThat(proxy.isAuthorizedCallerUid(10_234)).isTrue();

        assertThat(verifierCalls.get()).isEqualTo(1);
        assertThat(proxy.getCachedUidCount()).isEqualTo(1);
    }

    @Test
    public void unauthorizedCaller_isNeverCached() {
        final AtomicInteger verifierCalls = new AtomicInteger();
        final SignatureTransactProxy proxy = new SignatureTransactProxy(
                null,
                uid -> {
                    verifierCalls.incrementAndGet();
                    return false;
                },
                () -> 1_000L,
                60_000L,
                16);

        assertThat(proxy.isAuthorizedCallerUid(20_001)).isFalse();
        assertThat(proxy.isAuthorizedCallerUid(20_001)).isFalse();

        assertThat(verifierCalls.get()).isEqualTo(2);
        assertThat(proxy.getCachedUidCount()).isEqualTo(0);
    }

    @Test
    public void expiredTtl_triggersReverification() {
        final AtomicInteger verifierCalls = new AtomicInteger();
        final AtomicLong nowMs = new AtomicLong(5_000L);
        final SignatureTransactProxy proxy = new SignatureTransactProxy(
                null,
                uid -> {
                    verifierCalls.incrementAndGet();
                    return verifierCalls.get() == 1;
                },
                nowMs::get,
                10_000L,
                16);

        assertThat(proxy.isAuthorizedCallerUid(10_500)).isTrue();
        nowMs.addAndGet(10_000L);
        assertThat(proxy.isAuthorizedCallerUid(10_500)).isFalse();
        assertThat(verifierCalls.get()).isEqualTo(2);
        assertThat(proxy.getCachedUidCount()).isEqualTo(0);
    }

    @Test
    public void invalidateCacheAndUid_forceImmediateReverification() {
        final AtomicInteger verifierCalls = new AtomicInteger();
        final SignatureTransactProxy proxy = new SignatureTransactProxy(
                null,
                uid -> {
                    verifierCalls.incrementAndGet();
                    return true;
                },
                () -> 1_000L,
                60_000L,
                16);

        assertThat(proxy.isAuthorizedCallerUid(10_100)).isTrue();
        assertThat(proxy.isAuthorizedCallerUid(10_101)).isTrue();
        assertThat(verifierCalls.get()).isEqualTo(2);

        proxy.invalidateUid(10_100);
        assertThat(proxy.isAuthorizedCallerUid(10_100)).isTrue();
        assertThat(proxy.isAuthorizedCallerUid(10_101)).isTrue();
        assertThat(verifierCalls.get()).isEqualTo(3);

        proxy.invalidateCache();
        assertThat(proxy.getCachedUidCount()).isEqualTo(0);
        assertThat(proxy.isAuthorizedCallerUid(10_101)).isTrue();
        assertThat(verifierCalls.get()).isEqualTo(4);
    }

    @Test
    public void cacheCapacity_evictsLeastRecentlyUsedUid() {
        final AtomicInteger verifierCalls = new AtomicInteger();
        final SignatureTransactProxy proxy = new SignatureTransactProxy(
                null,
                uid -> {
                    verifierCalls.incrementAndGet();
                    return true;
                },
                () -> 1_000L,
                60_000L,
                2);

        assertThat(proxy.isAuthorizedCallerUid(1)).isTrue();
        assertThat(proxy.isAuthorizedCallerUid(2)).isTrue();
        // Touch UID 1 so UID 2 becomes least recently used.
        assertThat(proxy.isAuthorizedCallerUid(1)).isTrue();
        assertThat(proxy.isAuthorizedCallerUid(3)).isTrue();

        assertThat(proxy.getCachedUidCount()).isEqualTo(2);
        assertThat(verifierCalls.get()).isEqualTo(3);

        // UID 1 is still cached; UID 2 was evicted and must re-verify.
        assertThat(proxy.isAuthorizedCallerUid(1)).isTrue();
        assertThat(verifierCalls.get()).isEqualTo(3);

        assertThat(proxy.isAuthorizedCallerUid(2)).isTrue();
        assertThat(verifierCalls.get()).isEqualTo(4);
    }
}
