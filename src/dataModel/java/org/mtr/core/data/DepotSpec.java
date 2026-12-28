package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.generator.javadsl.Size;

@Generate
@JavaExtends("org.mtr.core.data.AreaBase<org.mtr.core.data.Depot, org.mtr.core.data.Siding>")
public class DepotSpec extends AreaBaseSpec {

	LongArrayList routeIds;

	@Range(min = 0) long lastGeneratedMillis;

	Depot.GeneratedStatus lastGeneratedStatus;

	long lastGeneratedFailedStartId;

	long lastGeneratedFailedEndId;

	long lastGeneratedFailedSidingCount;

	boolean useRealTime;

	@Range(min = 0) @Size(min = 24, max = 24) LongArrayList frequencies;

	LongArrayList realTimeDepartures;

	boolean repeatInfinitely;

	long cruisingAltitude = 256;
}
