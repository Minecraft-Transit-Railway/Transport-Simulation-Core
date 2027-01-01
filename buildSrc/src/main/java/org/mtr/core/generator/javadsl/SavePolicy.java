package org.mtr.core.generator.javadsl;

public enum SavePolicy {
	TRACKED,
	TRACKED_DEFERRED,
	ALWAYS_DEFERRED,
	ALWAYS;

	String suffix() {
		return switch (this) {
			case TRACKED -> "Tracked";
			case TRACKED_DEFERRED -> "TrackedDeferred";
			case ALWAYS_DEFERRED -> "AlwaysDeferred";
			case ALWAYS -> "Always";
		};
	}
}
