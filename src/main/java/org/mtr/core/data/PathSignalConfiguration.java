package org.mtr.core.data;

import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Directed signals in one dimension. Edits and refresh requests run on the simulator thread. */
public final class PathSignalConfiguration {
	private final Map<SignalLocation, Boolean> followingBySignal = new HashMap<>();
	private @Nullable Snapshot snapshot;

	public void set(SignalLocation signal, boolean allowFollowing) {
		final Boolean previous = followingBySignal.put(Objects.requireNonNull(signal), allowFollowing);
		if (previous == null || previous != allowFollowing) snapshot = null;
	}

	public void remove(SignalLocation signal) {
		if (followingBySignal.remove(signal) != null) snapshot = null;
	}

	public void clear() {
		followingBySignal.clear();
		snapshot = null;
	}

	/** Immutable static configuration, including exclusive entrances and signals outside active plans. */
	public Map<SignalLocation, Boolean> signals() {
		return snapshot(true).followingBySignal();
	}

	/** Missing means no signal. A present false value means an exclusive entrance. */
	record Snapshot(boolean usePathBasedSignaling, Map<SignalLocation, Boolean> followingBySignal) {
		static final Snapshot SIMPLE = new Snapshot(false, Map.of());
	}

	Snapshot snapshot(boolean usePathBasedSignaling) {
		if (!usePathBasedSignaling) return Snapshot.SIMPLE;
		if (snapshot == null) snapshot = new Snapshot(true, Map.copyOf(followingBySignal));
		return snapshot;
	}
}
