package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Override the key used by named readers and writers. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface SerializedName {
	String value();
}
