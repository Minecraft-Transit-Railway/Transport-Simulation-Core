package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.DUMP)
public class StopsWithArrivalsAndDeparturesSpec {

	ObjectArrayList<String> stopIds;

	ObjectArrayList<ArrivalAndDeparture> arrivalsAndDepartures;

	ObjectArrayList<StopWithDistance> nearbyStopIds;

	boolean limitedExceeded;
}
