package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateRequestDto;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.generator.javadsl.SavedEntity;
import org.mtr.core.generator.javadsl.Size;

@Generate
@GenerateRequestDto
@SavedEntity(Landmark.class)
@JavaExtends("org.mtr.core.data.SimpleAreaBase")
public class LandmarkCommonSpec extends AreaBaseSpec {

	boolean useRealTime;

	@Range(min = 0) @Size(min = 24, max = 24) LongArrayList densities;
}
