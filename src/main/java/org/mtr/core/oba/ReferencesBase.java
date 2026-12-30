package org.mtr.core.oba;

import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;
import org.mtr.core.generated.oba.ReferencesBaseSchema;
import org.mtr.core.simulation.Simulator;

public abstract class ReferencesBase extends ReferencesBaseSchema {

	protected ReferencesBase(References references) {
		super(references);
	}

	protected ReferencesBase(Fields fields) {
		super(fields);
	}

	public final void addRoute(int routeColor) {
		if (isIncludeReferences()) {
			references.addRoute(routeColor);
		}
	}

	public final void addStop(long platformId) {
		if (isIncludeReferences()) {
			references.addStop(platformId);
		}
	}

	public final void addTrip(Trip trip) {
		if (isIncludeReferences()) {
			references.addTrip(trip);
		}
	}

	@Nullable
	public abstract JsonObject toJson(Simulator simulator);

	protected abstract boolean isIncludeReferences();
}
