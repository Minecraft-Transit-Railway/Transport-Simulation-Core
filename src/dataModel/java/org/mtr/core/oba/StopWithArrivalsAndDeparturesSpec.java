package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class StopWithArrivalsAndDeparturesSpec {

	@Final String stopId;

	ObjectArrayList<ArrivalAndDeparture> arrivalsAndDepartures;

	ObjectArrayList<String> nearbyStopIds;
}
