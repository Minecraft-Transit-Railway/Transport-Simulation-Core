package org.mtr.core.simulation;

import java.util.Set;
import java.util.regex.Pattern;

/** Logical table identifiers are independent of the physical directory convention. */
public record TableId(String namespace, String path) {
	private static final Pattern NAME = Pattern.compile("[a-z0-9_][a-z0-9_.-]*");
	private static final Pattern DEVICE = Pattern.compile("(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?");
	private static final Set<String> RESERVED = Set.of("manifest.json", "always", "tracked_deferred", "simulation_state",
			"path-signals.msgpack", "mtr-migration", "signal-blocks");

	public TableId {
		validateName(namespace);
		validateName(path);
		if (namespace.equals("mtr") && RESERVED.contains(path)) throw new IllegalArgumentException("Reserved storage path " + path);
	}

	static void validateName(String name) {
		if (!NAME.matcher(name).matches() || name.endsWith(".") || DEVICE.matcher(name).matches()) {
			throw new IllegalArgumentException("Invalid storage name " + name);
		}
	}

	public String directoryName() {
		return namespace.equals("mtr") ? path : namespace + "+" + path;
	}

	@Override
	public String toString() {
		return namespace + ":" + path;
	}
}
