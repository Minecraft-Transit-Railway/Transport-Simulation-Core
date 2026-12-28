package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Missing-key value for reader construction. Use plain text, a number, a boolean or an enum constant name. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface ReadDefault {
	String value();
}
