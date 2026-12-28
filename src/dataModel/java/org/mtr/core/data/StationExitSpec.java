package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class StationExitSpec {

	String name;

	ObjectArrayList<String> destinations;
}
