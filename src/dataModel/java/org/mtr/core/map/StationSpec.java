package org.mtr.core.map;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class StationSpec {

	@Final String id;

	@Final String name;

	@Final long color;

	@Final long zone1;

	@Final long zone2;

	@Final long zone3;

	ObjectArrayList<String> connections;
}
