package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateRequestDto;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.NoC2S;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.generator.javadsl.Save;
import org.mtr.core.generator.javadsl.SavePolicy;
import org.mtr.core.generator.javadsl.Size;

@Generate
@GenerateRequestDto
@JavaExtends(AreaBase.class)
public class DepotCommonSpec extends AreaBaseSpec {

	LongArrayList routeIds;

	@Save(SavePolicy.TRACKED_DEFERRED) @NoC2S @Range(min = 0) long lastGeneratedMillis;

	@Save(SavePolicy.TRACKED_DEFERRED) @NoC2S DepotCommon.GenerationResult generationResult;

	@Save(SavePolicy.TRACKED_DEFERRED) @NoC2S ObjectArrayList<ParamMessage> generationErrors;

	boolean useRealTime;

	@Range(min = 0) @Size(min = 24, max = 24) LongArrayList frequencies;

	LongArrayList realTimeDepartures;

	boolean repeatInfinitely;

	boolean usePathBasedSignaling;

	long cruisingAltitude = 256;
}
