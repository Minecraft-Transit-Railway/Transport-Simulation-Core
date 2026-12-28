package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Route;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class ArrivalResponseSpec {

	@Final String destination;

	@Final long arrival;

	@Final long departure;

	@Final long deviation;

	@Final boolean realtime;

	@Final long departureIndex;

	@Final boolean isTerminating;

	@Final long routeId;

	@Final String routeName;

	@Final String routeNumber;

	@Final @Range(min = 0, max = 16777215) long routeColor;

	@Final Route.CircularState circularState;

	@Final long platformId;

	@Final String platformName;

	ObjectArrayList<CarDetails> cars;
}
