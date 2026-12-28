package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaExtends("org.mtr.core.data.AreaBase<org.mtr.core.data.Station, org.mtr.core.data.Platform>")
public class StationSpec extends AreaBaseSpec {

	long zone1;

	long zone2;

	long zone3;

	ObjectArrayList<StationExit> exits;
}
