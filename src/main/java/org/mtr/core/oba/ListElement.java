package org.mtr.core.oba;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generated.oba.ListElementSchema;
import org.mtr.core.simulation.Simulator;

import java.util.function.Function;

public final class ListElement<T> extends ListElementSchema {

	private final ObjectArrayList<T> list = new ObjectArrayList<>();
	private final boolean includeReferences;
	private final Function<T, JsonObject> encode;

	public static final int MAX_ENTRIES = 100;

	private ListElement(boolean includeReferences, Function<T, JsonObject> encode) {
		super(false, new References());
		this.includeReferences = includeReferences;
		this.encode = encode;
	}

	@Override
	public JsonObject toJson(Simulator simulator) {
		references.build(simulator);
		final JsonObject result = encodeJson();
		final JsonArray entries = new JsonArray();
		list.forEach(entry -> entries.add(encode.apply(entry)));
		result.add("list", entries);
		return result;
	}

	@Override
	protected boolean isIncludeReferences() {
		return includeReferences;
	}

	public boolean add(T entry) {
		if (list.size() == MAX_ENTRIES) {
			limitedExceeded = true;
			return false;
		} else {
			list.add(entry);
			return true;
		}
	}

	public static <T> ListElement<T> create(boolean includeReferences, Agency agency, Function<T, JsonObject> encode) {
		final ListElement<T> listElement = new ListElement<>(includeReferences, encode);
		if (includeReferences) {
			listElement.references.addAgency(agency);
		}
		return listElement;
	}
}
