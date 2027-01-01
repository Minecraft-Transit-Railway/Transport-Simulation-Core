package org.mtr.core.oba;

import com.google.gson.JsonObject;
import org.jspecify.annotations.Nullable;
import org.mtr.core.simulation.Simulator;

import java.util.function.Function;

public final class SingleElement<T> extends ReferencesBase {

	@Nullable
	private T entry;
	private final boolean includeReferences;
	private final Function<T, JsonObject> encode;

	private SingleElement(boolean includeReferences, Function<T, JsonObject> encode) {
		super(new References());
		this.includeReferences = includeReferences;
		this.encode = encode;
	}

	@Nullable
	@Override
	public JsonObject toJson(Simulator simulator) {
		if (entry == null) {
			return null;
		} else {
			references.build(simulator);
			final JsonObject result = encodeJson();
			result.add("entry", encode.apply(entry));
			return result;
		}
	}

	@Override
	protected boolean isIncludeReferences() {
		return includeReferences;
	}

	public void set(T entry) {
		this.entry = entry;
	}

	public static <T> SingleElement<T> create(boolean includeReferences, Agency agency, Function<T, JsonObject> encode) {
		final SingleElement<T> singleElement = new SingleElement<>(includeReferences, encode);
		if (includeReferences) {
			singleElement.references.addAgency(agency);
		}
		return singleElement;
	}
}
