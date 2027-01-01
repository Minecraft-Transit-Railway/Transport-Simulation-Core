package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Override the union in declaration order. A sole empty string preserves the old SignResource DTO. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface TsEnum {
	String[] value();
}
