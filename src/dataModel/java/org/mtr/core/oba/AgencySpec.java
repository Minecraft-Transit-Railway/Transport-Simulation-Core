package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class AgencySpec {

	@Final String id;

	@Final String name;

	@Final String url;

	@Final String timezone;

	String lang;

	String phone;

	String fareUrl;

	String email;
}
