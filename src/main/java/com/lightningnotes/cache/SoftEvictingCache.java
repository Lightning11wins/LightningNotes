package com.lightningnotes.cache;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Thread-safe cache with a soft size cap that evicts only stale entries unused
 * for at least staleAfterMs, preventing thrashing when active working sets exceed the cap.
 */
public final class SoftEvictingCache<K, V> {
	private static final class Entry<V> {
		final V value;
		volatile long lastUsedMs;

		Entry(V value, long lastUsedMs) {
			this.value = value;
			this.lastUsedMs = lastUsedMs;
		}
	}

	private final int softMaxSize;
	private final long staleAfterMs;
	private final ConcurrentHashMap<K, Entry<V>> entries = new ConcurrentHashMap<>();

	public SoftEvictingCache(int softMaxSize, long staleAfterMs) {
		if (softMaxSize < 1) {
			throw new IllegalArgumentException("Failed to create cache: softMaxSize must be positive, got " + softMaxSize);
		}
		if (staleAfterMs < 0L) {
			throw new IllegalArgumentException("Failed to create cache: staleAfterMs must be non-negative, got " + staleAfterMs);
		}
		this.softMaxSize = softMaxSize;
		this.staleAfterMs = staleAfterMs;
	}

	public V get(K key, long nowMs) {
		Entry<V> entry = entries.get(key);
		if (entry == null) {
			return null;
		}
		entry.lastUsedMs = nowMs;
		return entry.value;
	}

	public V put(K key, V value, long nowMs) {
		Entry<V> prev = entries.put(key, new Entry<>(value, nowMs));
		return prev == null ? null : prev.value;
	}

	/**
	 * When size exceeds softMaxSize, evicts the oldest entries unused for at least staleAfterMs
	 * until size reaches softMaxSize or no stale entries remain.
	 */
	public int evictStale(long nowMs, BiConsumer<K, V> onEvict) {
		if (entries.size() <= softMaxSize) {
			return 0;
		}

		List<Map.Entry<K, Entry<V>>> stale = new ArrayList<>();
		for (Map.Entry<K, Entry<V>> item : entries.entrySet()) {
			if (nowMs - item.getValue().lastUsedMs >= staleAfterMs) {
				stale.add(item);
			}
		}
		if (stale.isEmpty()) {
			return 0;
		}

		stale.sort(Comparator.comparingLong(e -> e.getValue().lastUsedMs));
		int evicted = 0;
		for (Map.Entry<K, Entry<V>> candidate : stale) {
			if (entries.size() <= softMaxSize) {
				break;
			}
			Entry<V> entry = candidate.getValue();
			if (nowMs - entry.lastUsedMs < staleAfterMs) {
				continue;
			}
			if (entries.remove(candidate.getKey(), entry)) {
				evicted++;
				if (onEvict != null) {
					onEvict.accept(candidate.getKey(), entry.value);
				}
			}
		}
		return evicted;
	}

	public void clear(BiConsumer<K, V> onEvict) {
		for (K key : new ArrayList<>(entries.keySet())) {
			Entry<V> removed = entries.remove(key);
			if (removed != null && onEvict != null) {
				onEvict.accept(key, removed.value);
			}
		}
	}

	public int size() {
		return entries.size();
	}
}
