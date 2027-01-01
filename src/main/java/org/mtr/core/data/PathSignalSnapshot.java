package org.mtr.core.data;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Immutable signal settings for a path generation request or a published siding plan. */
record PathSignalSnapshot(boolean usePathBasedSignaling, Map<SignalLocation, PathSignalConfiguration> signals) {
	static final PathSignalSnapshot SIMPLE = new PathSignalSnapshot(false, Map.of());

	PathSignalSnapshot {
		// A published plan must be independent of subsequent edits and retain its serialization order.
		signals = Collections.unmodifiableMap(new LinkedHashMap<>(signals));
	}
}
