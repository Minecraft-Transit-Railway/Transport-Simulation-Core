package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.InterchangeRouteNamesForColorSchema;

import java.io.IOException;
import java.util.Collections;
import java.util.function.Consumer;

public final class InterchangeRouteNamesForColor extends InterchangeRouteNamesForColorSchema implements Comparable<InterchangeRouteNamesForColor> {

	public InterchangeRouteNamesForColor(long color) {
		super(color);
	}

	public InterchangeRouteNamesForColor(Fields fields) {
		super(fields);
	}

	public InterchangeRouteNamesForColor(MessageUnpacker in) throws IOException {
		super(in);
	}

	public void forEach(Consumer<String> consumer) {
		Collections.sort(routeNames);
		routeNames.forEach(consumer);
	}

	int getColor() {
		return (int) (color & 0xFFFFFF);
	}

	void addRouteName(String routeName) {
		if (!routeNames.contains(routeName)) {
			routeNames.add(routeName);
		}
	}

	void addRouteNames(ObjectArrayList<String> routeNames) {
		this.routeNames.addAll(routeNames);
	}

	@Override
	public int compareTo(InterchangeRouteNamesForColor interchangeRouteNamesForColor) {
		return Long.compare(color, interchangeRouteNamesForColor.color);
	}
}
