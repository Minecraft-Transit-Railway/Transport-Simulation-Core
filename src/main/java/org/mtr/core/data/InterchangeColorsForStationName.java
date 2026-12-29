package org.mtr.core.data;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.InterchangeColorsForStationNameSchema;

import java.io.IOException;

public class InterchangeColorsForStationName extends InterchangeColorsForStationNameSchema {

	public InterchangeColorsForStationName(String stationName) {
		super(stationName);
	}

	public InterchangeColorsForStationName(Fields fields) {
		super(fields);
	}

	public InterchangeColorsForStationName(MessageUnpacker in) throws IOException {
		super(in);
	}

	public void forEach(ColorConsumer consumer) {
		interchangeRouteNamesForColorList.sort((interchangeRouteNamesForColor1, interchangeRouteNamesForColor2) -> interchangeRouteNamesForColor2.getColor() - interchangeRouteNamesForColor1.getColor());
		interchangeRouteNamesForColorList.forEach(interchangeRouteNamesForColor -> consumer.accept(interchangeRouteNamesForColor.getColor(), interchangeRouteNamesForColor));
	}

	public void addColor(InterchangeRouteNamesForColor interchangeRouteNamesForColor) {
		interchangeRouteNamesForColorList.add(interchangeRouteNamesForColor);
	}

	String getStationName() {
		return stationName;
	}

	@FunctionalInterface
	public interface ColorConsumer {
		void accept(int color, InterchangeRouteNamesForColor interchangeRouteNamesForColor);
	}
}
