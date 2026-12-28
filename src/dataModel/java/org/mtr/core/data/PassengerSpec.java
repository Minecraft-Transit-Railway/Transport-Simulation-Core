package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaExtends("org.mtr.core.data.NameColorDataBase")
public class PassengerSpec extends NameColorDataBaseSpec {

	ObjectArrayList<PassengerDirection> directions;

	long homeId;

	long startLandmarkId;

	long endLandmarkId;

	long landmarkVisitStartTime;

	long landmarkVisitEndTime;

	long sidingId;

	long vehicleId;

	long vehicleCarNumber;
}
