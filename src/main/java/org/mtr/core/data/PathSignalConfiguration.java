package org.mtr.core.data;

import org.jspecify.annotations.Nullable;
import org.mtr.core.tool.Angle;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Directed signals in one dimension. Edits and refresh requests run on the simulator thread. */
public final class PathSignalConfiguration {
	private final Map<Position, RailNode> nodes = new HashMap<>();
	private @Nullable Snapshot snapshot;

	/** Live, read-only view of the sparse configuration table. */
	public Collection<RailNode> nodes() {
		return Collections.unmodifiableCollection(nodes.values());
	}

	/** Insert one decoded configuration row before plan compilation. */
	public void addNode(RailNode node) {
		if (node.isDefault()) return;
		if (nodes.putIfAbsent(node.position(), node) != null) {
			throw new IllegalArgumentException("Duplicate rail node at " + node.position());
		}
		snapshot = null;
	}

	public void set(SignalLocation signal, boolean allowFollowing) {
		edit(signal, allowFollowing);
	}

	public void remove(SignalLocation signal) {
		edit(signal, null);
	}

	private void edit(SignalLocation signal, @Nullable Boolean following) {
		final Position position = signal.position();
		final Angle direction = signal.travelDirection();
		final RailNode current = nodes.get(position);
		if (Objects.equals(current == null ? null : current.signals().get(direction), following)) return;
		final Map<Angle, Boolean> updated = new EnumMap<>(Angle.class);
		if (current != null) updated.putAll(current.signals());
		if (following == null) updated.remove(direction);
		else updated.put(direction, following);
		final RailNode node = new RailNode(position, updated);
		if (node.isDefault()) nodes.remove(position);
		else nodes.put(position, node);
		snapshot = null;
	}

	public void removeNode(Position position) {
		if (nodes.remove(position) != null) snapshot = null;
	}

	public void clear() {
		nodes.clear();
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
		if (snapshot == null) {
			final Map<SignalLocation, Boolean> signals = new HashMap<>();
			nodes.forEach((position, node) -> node.signals().forEach((direction, following) ->
					signals.put(new SignalLocation(position, direction), following)));
			snapshot = new Snapshot(true, Map.copyOf(signals));
		}
		return snapshot;
	}
}
