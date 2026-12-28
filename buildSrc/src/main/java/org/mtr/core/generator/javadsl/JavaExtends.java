package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Qualified business superclass. With model inheritance it must bridge to the generated parent. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface JavaExtends {
	String value();
}
