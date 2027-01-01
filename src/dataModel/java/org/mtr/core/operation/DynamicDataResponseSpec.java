package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Lift;
import org.mtr.core.data.Passenger;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.UseFields;

@Generate
public class DynamicDataResponseSpec {

	@Final String clientId;

	ObjectArrayList<VehicleUpdate> vehiclesToUpdate;

	LongArrayList vehiclesToKeep;

	ObjectArrayList<@UseFields Lift> liftsToUpdate;

	LongArrayList liftsToKeep;

	ObjectArrayList<@UseFields Passenger> passengersToUpdate;

	LongArrayList passengersToKeep;

	ObjectArrayList<SignalBlockUpdate> signalBlockUpdates;
}
