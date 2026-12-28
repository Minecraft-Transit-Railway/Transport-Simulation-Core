package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class StopWithArrivalsAndDeparturesSpec {

	@Final String stopId;

	ObjectArrayList<ArrivalAndDeparture> arrivalsAndDepartures;

	ObjectArrayList<String> nearbyStopIds;
}
