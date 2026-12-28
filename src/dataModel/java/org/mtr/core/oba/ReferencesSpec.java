package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class ReferencesSpec {

	ObjectArrayList<Agency> agencies;

	ObjectArrayList<Route> routes;

	ObjectArrayList<Stop> stops;

	ObjectArrayList<Trip> trips;
}
