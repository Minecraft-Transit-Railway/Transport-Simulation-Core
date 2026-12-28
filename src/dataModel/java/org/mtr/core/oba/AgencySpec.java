package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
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
