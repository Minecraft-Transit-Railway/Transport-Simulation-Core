package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Depot;
import org.mtr.core.data.Home;
import org.mtr.core.data.Landmark;
import org.mtr.core.data.Lift;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Rail;
import org.mtr.core.data.Route;
import org.mtr.core.data.Siding;
import org.mtr.core.data.SignalModification;
import org.mtr.core.data.Station;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class UpdateDataRequestSpec {

	ObjectArrayList<Station> stations;

	ObjectArrayList<Platform> platforms;

	ObjectArrayList<Siding> sidings;

	ObjectArrayList<Route> routes;

	ObjectArrayList<Depot> depots;

	ObjectArrayList<Lift> lifts;

	ObjectArrayList<Rail> rails;

	ObjectArrayList<SignalModification> signalModifications;

	ObjectArrayList<Home> homes;

	ObjectArrayList<Landmark> landmarks;
}
