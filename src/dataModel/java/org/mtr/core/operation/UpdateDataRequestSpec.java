package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.DepotCommon;
import org.mtr.core.data.HomeCommon;
import org.mtr.core.data.LandmarkCommon;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Rail;
import org.mtr.core.data.Route;
import org.mtr.core.data.SidingCommon;
import org.mtr.core.data.SignalModification;
import org.mtr.core.data.Station;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class UpdateDataRequestSpec {

	ObjectArrayList<Station.Request> stations;

	ObjectArrayList<Platform.Request> platforms;

	ObjectArrayList<SidingCommon.Request> sidings;

	ObjectArrayList<Route.Request> routes;

	ObjectArrayList<DepotCommon.Request> depots;

	ObjectArrayList<LiftCustomizationRequest> lifts;

	ObjectArrayList<Rail.Request> rails;

	ObjectArrayList<SignalModification> signalModifications;

	ObjectArrayList<HomeCommon.Request> homes;

	ObjectArrayList<LandmarkCommon.Request> landmarks;
}
