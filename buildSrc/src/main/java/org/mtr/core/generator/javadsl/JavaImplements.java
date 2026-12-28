package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Qualified additional interfaces for the generated class. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface JavaImplements {
	String[] value();
}
