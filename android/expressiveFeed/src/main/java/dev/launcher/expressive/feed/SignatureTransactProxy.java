package dev.launcher.expressive.feed;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Relays overlay Binder transactions as the companion process while rejecting every caller that
 * is not both an Expressive Launcher package and signed by the same certificate.
 *
 * Verified calling UIDs are cached in a small, TTL-bounded, invalidatable LRU map so high-frequency
 * 120Hz scroll transactions do not trigger two synchronous PackageManager IPCs per frame.
 */
final class SignatureTransactProxy extends Binder {
    static final long DEFAULT_CACHE_TTL_MS = 60_000L;
    static final int DEFAULT_MAX_CACHE_ENTRIES = 16;

    interface CallerVerifier {
        boolean isAllowed(int callingUid);
    }

    interface Clock {
        long elapsedRealtime();
    }

    private final IBinder target;
    private final CallerVerifier callerVerifier;
    private final Clock clock;
    private final long cacheTtlMs;
    private final LinkedHashMap<Integer, Long> verifiedUidCache;

    SignatureTransactProxy(Context context, IBinder target, String claimedLauncherPackage) {
        this(
                target,
                createPackageManagerVerifier(context.getApplicationContext(), claimedLauncherPackage),
                SystemClock::elapsedRealtime,
                DEFAULT_CACHE_TTL_MS,
                DEFAULT_MAX_CACHE_ENTRIES);
    }

    SignatureTransactProxy(
            IBinder target,
            CallerVerifier callerVerifier,
            Clock clock,
            long cacheTtlMs,
            int maxCacheEntries) {
        this.target = target;
        this.callerVerifier = callerVerifier;
        this.clock = clock;
        this.cacheTtlMs = Math.max(0L, cacheTtlMs);
        final int capacity = Math.max(1, maxCacheEntries);
        this.verifiedUidCache = new LinkedHashMap<Integer, Long>(capacity, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, Long> eldest) {
                return size() > capacity;
            }
        };
    }

    private static CallerVerifier createPackageManagerVerifier(
            Context appContext, String claimedLauncherPackage) {
        final PackageManager packageManager = appContext.getPackageManager();
        final int selfUid = Process.myUid();
        return callingUid -> FeedCallerPolicy.isAllowedCaller(
                packageManager.getPackagesForUid(callingUid),
                packageManager.checkSignatures(callingUid, selfUid),
                claimedLauncherPackage);
    }

    boolean isAuthorizedCallerUid(int callingUid) {
        final long now = clock.elapsedRealtime();
        if (cacheTtlMs > 0L) {
            synchronized (verifiedUidCache) {
                final Long verifiedAt = verifiedUidCache.get(callingUid);
                if (verifiedAt != null) {
                    final long age = now - verifiedAt;
                    if (age >= 0L && age < cacheTtlMs) {
                        return true;
                    }
                    verifiedUidCache.remove(callingUid);
                }
            }
        }

        final boolean allowed = callerVerifier.isAllowed(callingUid);
        if (allowed && cacheTtlMs > 0L) {
            synchronized (verifiedUidCache) {
                verifiedUidCache.put(callingUid, now);
            }
        }
        return allowed;
    }

    void invalidateCache() {
        synchronized (verifiedUidCache) {
            verifiedUidCache.clear();
        }
    }

    void invalidateUid(int callingUid) {
        synchronized (verifiedUidCache) {
            verifiedUidCache.remove(callingUid);
        }
    }

    int getCachedUidCount() {
        synchronized (verifiedUidCache) {
            return verifiedUidCache.size();
        }
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        final int callingUid = Binder.getCallingUid();
        if (!isAuthorizedCallerUid(callingUid)) {
            throw new SecurityException("Caller is not an authorized Expressive Launcher");
        }

        // Ensure Google observes this deliberately debuggable bridge as the Binder caller rather
        // than the non-debuggable launcher whose private overlay request it would reject.
        final long identity = Binder.clearCallingIdentity();
        try {
            return target.transact(code, data, reply, flags);
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }
}
