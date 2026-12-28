package org.mtr.legacy.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaImplements;

@Generate
@JavaImplements("org.mtr.core.serializer.SerializedDataBaseWithId")
public class RailNodeSpec {

	long node_pos;

	ObjectArrayList<RailNodeConnection> rail_connections;
}
