package com.lightningnotes.cache;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tracks in-flight lookups and retry cooldowns for failed or missing remote profiles.
 */
public final class LookupCooldownTracker {
	private enum State {
		IN_FLIGHT,
		FAILED,
		NOT_FOUND
	}

	private record Entry(State state, long retryAfterMs) {
	}

	private final long failedCooldownMs;
	private final long notFoundTtlMs;
	private final ConcurrentHashMap<String, Entry> states = new ConcurrentHashMap<>();

	public LookupCooldownTracker(long failedCooldownMs, long notFoundTtlMs) {
		if (failedCooldownMs < 0L || notFoundTtlMs < 0L) {
			throw new IllegalArgumentException(
				"Failed to create lookup tracker: cooldowns must be non-negative (" + failedCooldownMs + ", " + notFoundTtlMs + ")"
			);
		}
		this.failedCooldownMs = failedCooldownMs;
		this.notFoundTtlMs = notFoundTtlMs;
	}

	/**
	 * Marks key as in-flight and returns true if no lookup is active and any cooldown has elapsed.
	 */
	public boolean tryStart(String key, long nowMs) {
		AtomicBoolean started = new AtomicBoolean(false);
		states.compute(key, (k, existing) -> {
			if (existing != null) {
				if (existing.state() == State.IN_FLIGHT || nowMs < existing.retryAfterMs()) {
					return existing;
				}
			}
			started.set(true);
			return new Entry(State.IN_FLIGHT, 0L);
		});
		return started.get();
	}

	public void markSuccess(String key) {
		states.remove(key);
	}

	public void markFailed(String key, long nowMs) {
		states.put(key, new Entry(State.FAILED, nowMs + failedCooldownMs));
	}

	public void markNotFound(String key, long nowMs) {
		states.put(key, new Entry(State.NOT_FOUND, nowMs + notFoundTtlMs));
	}

	public void pruneExpired(long nowMs) {
		states.entrySet().removeIf(e -> e.getValue().state() != State.IN_FLIGHT && nowMs >= e.getValue().retryAfterMs());
	}

	public int size() {
		return states.size();
	}
}
