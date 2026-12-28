package org.mtr.core.map;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Route.CircularState;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.TsEnum;

@Generate
public class RouteSpec {

	@Final String id;

	@Final String name;

	@Final long color;

	@Final String number;

	@Final String type;

	@Final @TsEnum({"NONE", "CLOCKWISE", "ANTICLOCKWISE"}) CircularState circularState;

	@Final boolean hidden;

	ObjectArrayList<RouteStation> stations;

	LongArrayList durations;

	ObjectArrayList<String> depots;
}
