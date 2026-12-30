package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateRequestDto;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.NoC2S;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.generator.javadsl.Size;

@Generate
@GenerateRequestDto
@JavaExtends(AreaBase.class)
public class DepotCommonSpec extends AreaBaseSpec {

	LongArrayList routeIds;

	@NoC2S @Range(min = 0) long lastGeneratedMillis;

	@NoC2S DepotCommon.GeneratedStatus lastGeneratedStatus;

	@NoC2S long lastGeneratedFailedStartId;

	@NoC2S long lastGeneratedFailedEndId;

	@NoC2S long lastGeneratedFailedSidingCount;

	boolean useRealTime;

	@Range(min = 0) @Size(min = 24, max = 24) LongArrayList frequencies;

	LongArrayList realTimeDepartures;

	boolean repeatInfinitely;

	boolean usePathBasedSignaling;

	long cruisingAltitude = 256;
}
