package org.mtr.core.data;

import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Sparse rail node settings in one dimension. Edits and refresh requests run on the simulator thread. */
public final class RailNodeConfiguration {
	private final Map<Position, RailNode> nodes = new HashMap<>();
	private @Nullable PathSignalSnapshot cachedSignalSnapshot;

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
		if (!node.signals().isEmpty()) cachedSignalSnapshot = null;
	}

	public void setSignal(SignalLocation signal, PathSignalConfiguration configuration) {
		editSignal(signal, Objects.requireNonNull(configuration));
	}

	public void removeSignal(SignalLocation signal) {
		editSignal(signal, null);
	}

	private void editSignal(SignalLocation signal, @Nullable PathSignalConfiguration configuration) {
		final Position position = signal.position();
		final RailNode current = nodes.get(position);
		if (current == null && configuration == null) return;
		final RailNode node = current == null ? new RailNode(position, Map.of()) : current;
		final RailNode updated = node.withSignal(signal.travelDirection(), configuration);
		if (updated == node) return;
		if (updated.isDefault()) nodes.remove(position);
		else nodes.put(position, updated);
		cachedSignalSnapshot = null;
	}

	public void removeNode(Position position) {
		final RailNode removed = nodes.remove(position);
		if (removed != null && !removed.signals().isEmpty()) cachedSignalSnapshot = null;
	}

	public void clearSignals() {
		signals().keySet().forEach(this::removeSignal);
	}

	/** All configured signals, including exclusive entrances and signals outside active plans. */
	public Map<SignalLocation, PathSignalConfiguration> signals() {
		return signalSnapshot(true).signals();
	}

	PathSignalSnapshot signalSnapshot(boolean usePathBasedSignaling) {
		if (!usePathBasedSignaling) return PathSignalSnapshot.SIMPLE;
		if (cachedSignalSnapshot == null) {
			final Map<SignalLocation, PathSignalConfiguration> signals = new HashMap<>();
			nodes.forEach((position, node) -> node.signals().forEach((direction, configuration) ->
					signals.put(new SignalLocation(position, direction), configuration)));
			cachedSignalSnapshot = new PathSignalSnapshot(true, signals);
		}
		return cachedSignalSnapshot;
	}
}
