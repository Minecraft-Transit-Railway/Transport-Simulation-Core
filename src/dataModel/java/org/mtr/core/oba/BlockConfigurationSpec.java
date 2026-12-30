package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class BlockConfigurationSpec {

	ObjectArrayList<String> activeServiceIds;

	ObjectArrayList<BlockTrip> inactiveServiceIds;

	ObjectArrayList<String> trips;
}
